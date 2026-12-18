<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import {
  Activity,
  CheckCircle2,
  Copy,
  CreditCard,
  ExternalLink,
  FileText,
  Gauge,
  KeyRound,
  Lock,
  Nfc,
  PlugZap,
  Radio,
  RefreshCw,
  ShieldAlert,
  Sparkles,
  Trash2,
  Wifi,
  Bluetooth,
  Zap,
} from 'lucide-vue-next'
import Modal from '@/components/Modal.vue'
import RawOutputDrawer from '@/components/RawOutputDrawer.vue'
import { useAuthGuard } from '@/composables/useAuthGuard'
import {
  parseBwmOutputs,
  parseHf14aInfo,
  parseHfSearch,
  parseHwTune,
  parseLfT55xxDetect,
  parseNdefOutput,
  type BlankInfo,
  type BwmInfo,
  type TuneInfo,
} from '@/parsers'
import { openExternal } from '@/services/backend'
import * as pm3Runner from '@/services/pm3Runner'
import { useCardsStore } from '@/stores/cards'
import { useConnectionStore } from '@/stores/connection'
import { useRfSessionStore } from '@/stores/rfSession'
import { useSettingsStore } from '@/stores/settings'
import { useToastStore } from '@/stores/toast'
import { stripAnsi } from '@/utils/ansi'
import { copyText, errorMessage } from '@/utils/format'

type SniffMode = '14a' | 'mf' | 'iclass' | 'lf'
type MfcSize = '1k' | '4k' | '2k' | 'mini'

const settings = useSettingsStore()
const connection = useConnectionStore()
const cards = useCardsStore()
const rfSession = useRfSessionStore()
const toast = useToastStore()
const authGuard = useAuthGuard()

const activeTool = ref<string | null>(null)
const hardwareBusy = computed(
  () => pm3Runner.isBusy.value || activeTool.value !== null || rfSession.isRunning,
)

const rawDrawer = reactive({
  open: false,
  title: '',
  command: '',
  output: '',
})

function openRaw(title: string, command: string, output: string) {
  rawDrawer.title = title
  rawDrawer.command = command
  rawDrawer.output = output
  rawDrawer.open = true
}

function requireConnected(): boolean {
  if (connection.isConnected) return true
  connection.quickConnectOpen = true
  toast.warning(settings.t('scan.connectFirst'))
  return false
}

// ------------------------------------------------------------------ 1. Sniff
const sniffMode = ref<SniffMode>('14a')
const sniffModes: Array<{ id: SniffMode; label: string }> = [
  { id: '14a', label: '14A' },
  { id: 'mf', label: 'MIFARE' },
  { id: 'iclass', label: 'iCLASS' },
  { id: 'lf', label: 'LF' },
]

async function startSniff() {
  if (!requireConnected() || hardwareBusy.value) return
  const allowed = await authGuard.requestAuthorization(settings.t('tools.sniffTitle'))
  if (!allowed) return
  await rfSession.startSniff(sniffMode.value)
}

// ------------------------------------------------------------------ 2. MFKey32
const mfkeySelectedCardId = ref('')
const mfkeyUid = ref('')
const mfkeySize = ref<MfcSize>('1k')
const mfcSizes: Array<{ id: MfcSize; label: string }> = [
  { id: '1k', label: '1K' },
  { id: '4k', label: '4K' },
  { id: '2k', label: '2K' },
  { id: 'mini', label: 'Mini' },
]

const savedMfcCards = computed(() =>
  cards.cards.filter((card) => card.summary.protocol === 'mfc'),
)

function onPickMfcCard() {
  const card = savedMfcCards.value.find((c) => c.id === mfkeySelectedCardId.value)
  if (!card) return
  mfkeyUid.value = card.summary.uid.replace(/\s+/g, '')
  const size = card.summary.sizeLabel?.toLowerCase() ?? ''
  if (size.includes('4k')) mfkeySize.value = '4k'
  else if (size.includes('2k')) mfkeySize.value = '2k'
  else if (size.includes('mini')) mfkeySize.value = 'mini'
  else mfkeySize.value = '1k'
}

async function startMfkey32() {
  if (!requireConnected() || hardwareBusy.value) return
  const allowed = await authGuard.requestAuthorization(settings.t('tools.mfkeyTitle'))
  if (!allowed) return
  await rfSession.startMfkey32(mfkeyUid.value, mfkeySize.value)
}

// ------------------------------------------------------------------ 3. Blank & Magic Check
const blankResult = ref<{
  hf: BlankInfo | null
  lf: BlankInfo | null
  command: string
  output: string
  ran: boolean
} | null>(null)

async function runBlankCheck() {
  if (!requireConnected() || hardwareBusy.value) return
  activeTool.value = 'blank'
  try {
    const hfOut = await pm3Runner.runCommand('hf 14a info', 20000)
    const lfOut = await pm3Runner.runCommand('lf t55xx detect', 20000)
    const hfParsed = parseHf14aInfo(hfOut.output)
    const lfParsed = parseLfT55xxDetect(lfOut.output)
    blankResult.value = {
      hf: hfParsed.ok ? hfParsed.data : null,
      lf: lfParsed.ok ? lfParsed.data : null,
      command: 'hf 14a info && lf t55xx detect',
      output: `> hf 14a info\n${hfOut.output}\n\n> lf t55xx detect\n${lfOut.output}`,
      ran: true,
    }
  } catch (err) {
    toast.error(settings.t('common.error'), errorMessage(err))
  } finally {
    activeTool.value = null
  }
}

// ------------------------------------------------------------------ 4. Antenna Tune
const tuneState = ref<{
  info: TuneInfo | null
  command: string
  output: string
} | null>(null)

function voltagePercent(volts: number | null): number {
  if (volts === null || !Number.isFinite(volts)) return 0
  return Math.min(100, Math.max(2, Math.round((volts / 36) * 100)))
}

function voltageTone(volts: number | null, verdict?: string): 'success' | 'warning' | 'danger' {
  const v = verdict?.toLowerCase()
  if (v === 'ok') return 'success'
  if (v === 'marginal') return 'warning'
  if (v === 'unusable') return 'danger'
  if (volts === null) return 'warning'
  if (volts >= 10) return 'success'
  if (volts >= 3) return 'warning'
  return 'danger'
}

function verdictLabel(verdict: string): string {
  const lower = verdict.toLowerCase()
  if (lower === 'ok') return 'OK'
  if (lower === 'marginal') return 'Marginal'
  if (lower === 'unusable') return 'Low'
  return verdict || '—'
}

async function runAntennaTune() {
  if (!requireConnected() || hardwareBusy.value) return
  activeTool.value = 'tune'
  try {
    const res = await pm3Runner.runCommand('hw tune', 30000)
    const parsed = parseHwTune(res.output, 'hw tune')
    tuneState.value = {
      info: parsed.ok ? parsed.data : null,
      command: 'hw tune',
      output: res.output,
    }
    if (!parsed.ok) {
      toast.warning(settings.t('tools.tuneTitle'), parsed.warnings[0] || settings.t('common.error'))
    }
  } catch (err) {
    toast.error(settings.t('common.error'), errorMessage(err))
  } finally {
    activeTool.value = null
  }
}

// ------------------------------------------------------------------ 5. T5577 Utilities
const t5577State = ref<{
  summary: string
  foundPassword?: string
  command: string
  output: string
} | null>(null)
const wipeConfirmOpen = ref(false)

async function runT5577Check() {
  if (!requireConnected() || hardwareBusy.value) return
  activeTool.value = 't5577'
  const cmd = 'lf t55xx chk -f t55xx_default_pwds'
  try {
    const res = await pm3Runner.runCommand(cmd, 45000)
    const clean = stripAnsi(res.output)
    const pwdMatch = clean.match(/found\s+valid\s+password\s*:\s*\[?\s*([0-9A-Fa-f]{8})\s*\]?/i)
    const firstUseful =
      clean
        .split(/\r?\n/)
        .map((l) => l.trim())
        .filter(Boolean)
        .slice(-2)
        .join(' · ') || 'Done'
    t5577State.value = {
      summary: pwdMatch ? `Password: ${pwdMatch[1].toUpperCase()}` : firstUseful,
      foundPassword: pwdMatch?.[1].toUpperCase(),
      command: cmd,
      output: res.output,
    }
  } catch (err) {
    toast.error(settings.t('common.error'), errorMessage(err))
  } finally {
    activeTool.value = null
  }
}

function promptT5577Wipe() {
  if (!requireConnected() || hardwareBusy.value) return
  wipeConfirmOpen.value = true
}

async function confirmT5577Wipe() {
  wipeConfirmOpen.value = false
  if (!requireConnected() || hardwareBusy.value) return
  const allowed = await authGuard.requestAuthorization(settings.t('tools.t5577Wipe'))
  if (!allowed) return
  activeTool.value = 't5577'
  const cmd = 'lf t55xx wipe'
  try {
    const res = await pm3Runner.runCommand(cmd, 30000)
    const clean = stripAnsi(res.output)
    const lines = clean.split(/\r?\n/).map((l) => l.trim()).filter(Boolean)
    t5577State.value = {
      summary: lines[lines.length - 1] || settings.t('common.done'),
      command: cmd,
      output: res.output,
    }
    toast.success(settings.t('tools.t5577Wipe'))
  } catch (err) {
    toast.error(settings.t('common.error'), errorMessage(err))
  } finally {
    activeTool.value = null
  }
}

// ------------------------------------------------------------------ 6. NDEF Reader
const ndefState = ref<{
  records: Array<{ type: string; value: string }>
  command: string
  output: string
  ran: boolean
} | null>(null)

function isHttpUrl(value: string): boolean {
  return /^https?:\/\//i.test(value.trim())
}

async function copyRecordValue(value: string) {
  try {
    await copyText(value)
    toast.success(settings.t('toast.copied'))
  } catch {
    toast.error(settings.t('toast.copyFailed'))
  }
}

function openRecordUrl(value: string) {
  if (!isHttpUrl(value)) return
  void openExternal(value.trim())
}

async function runNdefRead() {
  if (!requireConnected() || hardwareBusy.value) return
  activeTool.value = 'ndef'
  try {
    const first = await pm3Runner.runCommand('hf 14a ndefread', 20000)
    const parsedFirst = parseNdefOutput(first.output)
    if (parsedFirst.ok && parsedFirst.data && parsedFirst.data.records.length > 0) {
      ndefState.value = {
        records: parsedFirst.data.records,
        command: 'hf 14a ndefread',
        output: first.output,
        ran: true,
      }
      return
    }

    const second = await pm3Runner.runCommand('hf mfu ndefread', 20000)
    const parsedSecond = parseNdefOutput(second.output)
    ndefState.value = {
      records: parsedSecond.ok && parsedSecond.data ? parsedSecond.data.records : [],
      command: 'hf 14a ndefread && hf mfu ndefread',
      output: `> hf 14a ndefread\n${first.output}\n\n> hf mfu ndefread\n${second.output}`,
      ran: true,
    }
  } catch (err) {
    toast.error(settings.t('common.error'), errorMessage(err))
  } finally {
    activeTool.value = null
  }
}

// ------------------------------------------------------------------ 7. Calypso Inspector
const calypsoState = ref<{
  rows: Array<{ label: string; value: string }>
  uid?: string
  command: string
  output: string
} | null>(null)

function extractCalypsoRows(raw: string): { uid?: string; rows: Array<{ label: string; value: string }> } {
  const searchRes = parseHfSearch(raw, 'hf calypso info')
  const lines = stripAnsi(raw)
    .replace(/\r\n/g, '\n')
    .split('\n')
    .map((line) =>
      line
        .replace(/^[\s\u2502\u251c\u2514\u2500]+/u, '')
        .replace(/^\[[=+!*?-]\]\s*/, '')
        .trim(),
    )
    .filter(Boolean)

  const rows: Array<{ label: string; value: string }> = []
  const seen = new Set<string>()
  for (const line of lines) {
    const kv = line.match(/^([A-Za-z][A-Za-z0-9 ()/_.-]{1,36}?)\s*(?:\.{2,}|:)\s*(.+)$/)
    if (!kv) continue
    const label = kv[1].trim()
    const value = kv[2].trim()
    const key = label.toLowerCase()
    if (!value || seen.has(key)) continue
    seen.add(key)
    rows.push({ label, value })
  }
  return {
    uid: searchRes.data?.uid || undefined,
    rows: rows.slice(0, 8),
  }
}

async function runCalypso(withDump = false) {
  if (!requireConnected() || hardwareBusy.value) return
  activeTool.value = 'calypso'
  const cmd = withDump ? 'hf calypso dump' : 'hf calypso info'
  try {
    const res = await pm3Runner.runCommand(cmd, 35000)
    const extracted = extractCalypsoRows(res.output)
    const prevOutput =
      withDump && calypsoState.value?.output ? `${calypsoState.value.output}\n\n> ${cmd}\n${res.output}` : res.output
    calypsoState.value = {
      uid: extracted.uid || calypsoState.value?.uid,
      rows: extracted.rows.length ? extracted.rows : (calypsoState.value?.rows ?? []),
      command: cmd,
      output: prevOutput,
    }
  } catch (err) {
    toast.error(settings.t('common.error'), errorMessage(err))
  } finally {
    activeTool.value = null
  }
}

// ------------------------------------------------------------------ 8. PM5 BWM Wireless & Standalone
const bwmState = ref<{
  supported: boolean
  info: BwmInfo | null
  command: string
  output: string
} | null>(null)
const standaloneConfirmOpen = ref(false)

function isUnsupportedBwmOutput(outputs: string[]): boolean {
  const joined = outputs.join('\n')
  return /unknown\s+command|unrecognized\s+command|not\s+(?:a\s+)?pm5|bwm\s+not\s+supported/i.test(
    joined,
  )
}

async function refreshBwm() {
  if (!requireConnected() || hardwareBusy.value) return
  activeTool.value = 'bwm'
  try {
    const [infoRes, wifiRes, bleRes, idleRes] = [
      await pm3Runner.runCommand('pm5 bwm info', 15000),
      await pm3Runner.runCommand('pm5 bwm wifi status', 15000),
      await pm3Runner.runCommand('pm5 bwm ble status', 15000),
      await pm3Runner.runCommand('pm5 bwm idle', 15000),
    ]
    const parsed = parseBwmOutputs({
      info: infoRes.output,
      wifi: wifiRes.output,
      ble: bleRes.output,
      idle: idleRes.output,
    })
    const combined = [
      `> pm5 bwm info\n${infoRes.output}`,
      `> pm5 bwm wifi status\n${wifiRes.output}`,
      `> pm5 bwm ble status\n${bleRes.output}`,
      `> pm5 bwm idle\n${idleRes.output}`,
    ].join('\n\n')
    const supported =
      parsed.ok &&
      !isUnsupportedBwmOutput([infoRes.output, wifiRes.output, bleRes.output, idleRes.output])
    bwmState.value = {
      supported,
      info: parsed.data,
      command: 'pm5 bwm info / wifi / ble / idle',
      output: combined,
    }
  } catch (err) {
    toast.error(settings.t('common.error'), errorMessage(err))
  } finally {
    activeTool.value = null
  }
}

async function runBwmToggle(command: string) {
  if (!requireConnected() || hardwareBusy.value) return
  activeTool.value = 'bwm'
  try {
    const res = await pm3Runner.runCommand(command, 15000)
    if (isUnsupportedBwmOutput([res.output])) {
      bwmState.value = {
        supported: false,
        info: null,
        command,
        output: res.output,
      }
      return
    }
    toast.success(command)
    activeTool.value = null
    await refreshBwm()
  } catch (err) {
    toast.error(settings.t('common.error'), errorMessage(err))
  } finally {
    activeTool.value = null
  }
}

function promptStandalone() {
  if (!requireConnected() || hardwareBusy.value) return
  standaloneConfirmOpen.value = true
}

async function confirmStandalone() {
  standaloneConfirmOpen.value = false
  if (!requireConnected() || hardwareBusy.value) return
  const allowed = await authGuard.requestAuthorization(settings.t('tools.bwmStandalone'))
  if (!allowed) return
  activeTool.value = 'bwm'
  try {
    const res = await pm3Runner.runCommand('hw standalone', 30000)
    bwmState.value = {
      supported: bwmState.value?.supported ?? true,
      info: bwmState.value?.info ?? null,
      command: 'hw standalone',
      output: bwmState.value?.output ? `${bwmState.value.output}\n\n> hw standalone\n${res.output}` : res.output,
    }
    toast.success(settings.t('tools.bwmStandalone'))
  } catch (err) {
    toast.error(settings.t('common.error'), errorMessage(err))
  } finally {
    activeTool.value = null
  }
}

function formatIdleTimeout(sec: number | null | undefined): string {
  if (sec === null || sec === undefined) return '—'
  if (sec === 0) return 'Off'
  if (sec >= 60 && sec % 60 === 0) return `${sec / 60} min`
  return `${sec} s`
}

onMounted(() => {
  if (!cards.loaded) {
    void cards.init()
  }
})
</script>

<template>
  <div class="page tools-page">
    <header class="page-head">
      <div>
        <h1 class="page-title">{{ settings.t('tools.title') }}</h1>
        <p class="page-subtitle">{{ settings.t('tools.subtitle') }}</p>
      </div>
      <div class="head-actions">
        <button
          v-if="!connection.isConnected"
          class="btn btn--primary btn--sm"
          @click="connection.quickConnectOpen = true"
        >
          <PlugZap :size="14" />
          {{ settings.t('common.connect') }}
        </button>
        <span v-else class="badge badge--success">
          <span class="status-dot status-dot--online" />
          {{ connection.portLabel }}
        </span>
      </div>
    </header>

    <div class="tools-grid">
      <!-- 1. RF Sniff -->
      <section class="panel tool-card">
        <div class="panel-head">
          <h2 class="panel-title">
            <Radio :size="15" />
            {{ settings.t('tools.sniffTitle') }}
          </h2>
          <span class="badge">{{ sniffModes.find((m) => m.id === sniffMode)?.label }}</span>
        </div>
        <div class="panel-body tool-body">
          <p class="tool-desc">{{ settings.t('tools.sniffDesc') }}</p>
          <div class="pill-row" role="group" :aria-label="settings.t('tools.sniffTitle')">
            <button
              v-for="mode in sniffModes"
              :key="mode.id"
              type="button"
              class="pill-btn"
              :class="{ 'pill-btn--active': sniffMode === mode.id }"
              @click="sniffMode = mode.id"
            >
              {{ mode.label }}
            </button>
          </div>
          <div class="tool-actions">
            <button
              class="btn btn--primary"
              :disabled="hardwareBusy"
              @click="startSniff"
            >
              <Radio :size="14" />
              {{ settings.t('tools.sniffStart') }}
            </button>
          </div>
        </div>
      </section>

      <!-- 2. MFKey32 Reader Attack -->
      <section class="panel tool-card">
        <div class="panel-head">
          <h2 class="panel-title">
            <KeyRound :size="15" />
            {{ settings.t('tools.mfkeyTitle') }}
          </h2>
          <span class="badge">{{ mfkeySize.toUpperCase() }}</span>
        </div>
        <div class="panel-body tool-body">
          <p class="tool-desc">{{ settings.t('tools.mfkeyDesc') }}</p>
          <div v-if="savedMfcCards.length" class="field">
            <label class="field-label" for="mfkey-card-select">
              {{ settings.t('cards.title') }} ({{ settings.t('common.optional') }})
            </label>
            <select
              id="mfkey-card-select"
              v-model="mfkeySelectedCardId"
              class="select"
              @change="onPickMfcCard"
            >
              <option value="">—</option>
              <option v-for="card in savedMfcCards" :key="card.id" :value="card.id">
                {{ card.name }} ({{ card.summary.uid }})
              </option>
            </select>
          </div>
          <div class="mfkey-inputs">
            <label class="field mfkey-inputs__uid">
              <span class="field-label">{{ settings.t('tools.mfkeyUid') }}</span>
              <input
                v-model="mfkeyUid"
                class="input input--mono"
                placeholder="A1B2C3D4"
                spellcheck="false"
              />
            </label>
            <div class="field">
              <span class="field-label">{{ settings.t('tools.mfkeySize') }}</span>
              <div class="pill-row">
                <button
                  v-for="s in mfcSizes"
                  :key="s.id"
                  type="button"
                  class="pill-btn"
                  :class="{ 'pill-btn--active': mfkeySize === s.id }"
                  @click="mfkeySize = s.id"
                >
                  {{ s.label }}
                </button>
              </div>
            </div>
          </div>
          <div class="tool-actions">
            <button
              class="btn btn--primary"
              :disabled="hardwareBusy"
              @click="startMfkey32"
            >
              <KeyRound :size="14" />
              {{ settings.t('tools.mfkeyStart') }}
            </button>
          </div>
        </div>
      </section>

      <!-- 3. Blank & Magic Check -->
      <section class="panel tool-card">
        <div class="panel-head">
          <h2 class="panel-title">
            <Sparkles :size="15" />
            {{ settings.t('tools.blankTitle') }}
          </h2>
          <button
            v-if="blankResult"
            class="btn btn--ghost btn--sm"
            @click="openRaw(settings.t('tools.blankTitle'), blankResult.command, blankResult.output)"
          >
            <FileText :size="13" />
            {{ settings.t('card.rawLog') }}
          </button>
        </div>
        <div class="panel-body tool-body">
          <p class="tool-desc">{{ settings.t('tools.blankDesc') }}</p>
          <div v-if="blankResult" class="tool-result">
            <div v-if="!blankResult.hf && !blankResult.lf" class="empty-note">
              {{ settings.t('scan.noCardTitle') }}
            </div>
            <div v-if="blankResult.hf" class="result-block">
              <div class="badge-row">
                <span class="badge badge--neutral">HF · {{ blankResult.hf.chipLabel }}</span>
                <span
                  class="badge"
                  :class="blankResult.hf.writable ? 'badge--success' : 'badge--warning'"
                >
                  {{ blankResult.hf.writable ? settings.t('clone.writable') : settings.t('clone.notBlankTitle') }}
                </span>
                <span
                  v-if="blankResult.hf.magicGen && blankResult.hf.magicGen !== 'none'"
                  class="badge badge--accent"
                >
                  {{ settings.t('card.magic') }}: {{ blankResult.hf.magicGen.toUpperCase() }}
                </span>
              </div>
              <p v-if="blankResult.hf.currentUid" class="result-meta mono">
                {{ settings.t('card.uid') }}: {{ blankResult.hf.currentUid }}
              </p>
            </div>
            <div v-if="blankResult.lf" class="result-block">
              <div class="badge-row">
                <span class="badge badge--neutral">LF · {{ blankResult.lf.chipLabel }}</span>
                <span
                  class="badge"
                  :class="blankResult.lf.writable ? 'badge--success' : 'badge--danger'"
                >
                  {{ blankResult.lf.writable ? settings.t('clone.blankDetected') : settings.t('clone.notBlankTitle') }}
                </span>
                <span
                  v-if="blankResult.lf.passwordProtected"
                  class="badge badge--danger"
                >
                  <Lock :size="11" />
                  T5577 Password Lock
                </span>
              </div>
              <p v-if="blankResult.lf.modulation" class="result-meta mono">
                {{ blankResult.lf.modulation }}
              </p>
            </div>
          </div>
          <div class="tool-actions">
            <button
              class="btn btn--primary"
              :disabled="hardwareBusy"
              @click="runBlankCheck"
            >
              <span v-if="activeTool === 'blank'" class="spinner spinner--sm" />
              <Sparkles v-else :size="14" />
              {{ settings.t('scan.checkBlank') }}
            </button>
          </div>
        </div>
      </section>

      <!-- 4. Antenna Tune -->
      <section class="panel tool-card">
        <div class="panel-head">
          <h2 class="panel-title">
            <Gauge :size="15" />
            {{ settings.t('tools.tuneTitle') }}
          </h2>
          <button
            v-if="tuneState"
            class="btn btn--ghost btn--sm"
            @click="openRaw(settings.t('tools.tuneTitle'), tuneState.command, tuneState.output)"
          >
            <FileText :size="13" />
            {{ settings.t('card.rawLog') }}
          </button>
        </div>
        <div class="panel-body tool-body">
          <p class="tool-desc">{{ settings.t('tools.tuneDesc') }}</p>
          <div v-if="tuneState?.info" class="tune-bars">
            <div class="tune-section">
              <div class="tune-section__head">
                <strong>{{ settings.t('tools.lfAntenna') }}</strong>
                <span
                  class="badge"
                  :class="`badge--${voltageTone(tuneState.info.lfPeakV ?? tuneState.info.lf125v, tuneState.info.lfVerdict)}`"
                >
                  {{ verdictLabel(tuneState.info.lfVerdict) }}
                </span>
              </div>
              <div v-if="tuneState.info.lf125v !== null" class="meter-row">
                <span class="meter-row__label mono">125 kHz</span>
                <div class="meter-track">
                  <span
                    class="meter-fill"
                    :class="`meter-fill--${voltageTone(tuneState.info.lf125v)}`"
                    :style="{ width: `${voltagePercent(tuneState.info.lf125v)}%` }"
                  />
                </div>
                <span class="meter-row__val mono">{{ tuneState.info.lf125v.toFixed(2) }} V</span>
              </div>
              <div v-if="tuneState.info.lf134v !== null" class="meter-row">
                <span class="meter-row__label mono">134 kHz</span>
                <div class="meter-track">
                  <span
                    class="meter-fill"
                    :class="`meter-fill--${voltageTone(tuneState.info.lf134v)}`"
                    :style="{ width: `${voltagePercent(tuneState.info.lf134v)}%` }"
                  />
                </div>
                <span class="meter-row__val mono">{{ tuneState.info.lf134v.toFixed(2) }} V</span>
              </div>
              <div v-if="tuneState.info.lfPeakV !== null" class="meter-row">
                <span class="meter-row__label mono">
                  Peak{{ tuneState.info.lfPeakKhz ? ` (${tuneState.info.lfPeakKhz.toFixed(1)} kHz)` : '' }}
                </span>
                <div class="meter-track">
                  <span
                    class="meter-fill"
                    :class="`meter-fill--${voltageTone(tuneState.info.lfPeakV)}`"
                    :style="{ width: `${voltagePercent(tuneState.info.lfPeakV)}%` }"
                  />
                </div>
                <span class="meter-row__val mono">{{ tuneState.info.lfPeakV.toFixed(2) }} V</span>
              </div>
            </div>

            <div class="tune-section">
              <div class="tune-section__head">
                <strong>{{ settings.t('tools.hfAntenna') }}</strong>
                <span
                  class="badge"
                  :class="`badge--${voltageTone(tuneState.info.hf1356v, tuneState.info.hfVerdict)}`"
                >
                  {{ verdictLabel(tuneState.info.hfVerdict) }}
                </span>
              </div>
              <div v-if="tuneState.info.hf1356v !== null" class="meter-row">
                <span class="meter-row__label mono">13.56 MHz</span>
                <div class="meter-track">
                  <span
                    class="meter-fill"
                    :class="`meter-fill--${voltageTone(tuneState.info.hf1356v, tuneState.info.hfVerdict)}`"
                    :style="{ width: `${voltagePercent(tuneState.info.hf1356v)}%` }"
                  />
                </div>
                <span class="meter-row__val mono">{{ tuneState.info.hf1356v.toFixed(2) }} V</span>
              </div>
            </div>
          </div>
          <div class="tool-actions">
            <button
              class="btn btn--primary"
              :disabled="hardwareBusy"
              @click="runAntennaTune"
            >
              <span v-if="activeTool === 'tune'" class="spinner spinner--sm" />
              <Gauge v-else :size="14" />
              {{ settings.t('tools.tuneRun') }}
            </button>
          </div>
        </div>
      </section>

      <!-- 5. T5577 Utilities -->
      <section class="panel tool-card">
        <div class="panel-head">
          <h2 class="panel-title">
            <ShieldAlert :size="15" />
            {{ settings.t('tools.t5577Title') }}
          </h2>
          <button
            v-if="t5577State"
            class="btn btn--ghost btn--sm"
            @click="openRaw(settings.t('tools.t5577Title'), t5577State.command, t5577State.output)"
          >
            <FileText :size="13" />
            {{ settings.t('card.rawLog') }}
          </button>
        </div>
        <div class="panel-body tool-body">
          <p class="tool-desc">{{ settings.t('tools.t5577Desc') }}</p>
          <div v-if="t5577State" class="tool-result">
            <div class="badge-row">
              <span
                class="badge"
                :class="t5577State.foundPassword ? 'badge--warning' : 'badge--neutral'"
              >
                {{ t5577State.summary }}
              </span>
            </div>
          </div>
          <div class="tool-actions">
            <button
              class="btn btn--outline"
              :disabled="hardwareBusy"
              @click="runT5577Check"
            >
              <span v-if="activeTool === 't5577'" class="spinner spinner--sm" />
              <CheckCircle2 v-else :size="14" />
              {{ settings.t('tools.t5577Chk') }}
            </button>
            <button
              class="btn btn--danger"
              :disabled="hardwareBusy"
              @click="promptT5577Wipe"
            >
              <Trash2 :size="14" />
              {{ settings.t('tools.t5577Wipe') }}
            </button>
          </div>
        </div>
      </section>

      <!-- 6. NDEF Reader -->
      <section class="panel tool-card">
        <div class="panel-head">
          <h2 class="panel-title">
            <Nfc :size="15" />
            {{ settings.t('tools.ndefTitle') }}
          </h2>
          <button
            v-if="ndefState"
            class="btn btn--ghost btn--sm"
            @click="openRaw(settings.t('tools.ndefTitle'), ndefState.command, ndefState.output)"
          >
            <FileText :size="13" />
            {{ settings.t('card.rawLog') }}
          </button>
        </div>
        <div class="panel-body tool-body">
          <p class="tool-desc">{{ settings.t('tools.ndefDesc') }}</p>
          <div v-if="ndefState" class="tool-result">
            <p v-if="!ndefState.records.length" class="empty-note">
              {{ settings.t('tools.ndefEmpty') }}
            </p>
            <ul v-else class="ndef-list">
              <li v-for="(rec, idx) in ndefState.records" :key="idx" class="ndef-item">
                <div class="ndef-item__main">
                  <span class="badge badge--accent">{{ rec.type }}</span>
                  <span class="ndef-item__val mono">{{ rec.value }}</span>
                </div>
                <div class="ndef-item__actions">
                  <button
                    class="icon-btn icon-btn--bordered"
                    :title="settings.t('common.copy')"
                    @click="copyRecordValue(rec.value)"
                  >
                    <Copy :size="14" />
                  </button>
                  <button
                    v-if="isHttpUrl(rec.value)"
                    class="icon-btn icon-btn--bordered"
                    :title="settings.t('common.open')"
                    @click="openRecordUrl(rec.value)"
                  >
                    <ExternalLink :size="14" />
                  </button>
                </div>
              </li>
            </ul>
          </div>
          <div class="tool-actions">
            <button
              class="btn btn--primary"
              :disabled="hardwareBusy"
              @click="runNdefRead"
            >
              <span v-if="activeTool === 'ndef'" class="spinner spinner--sm" />
              <Nfc v-else :size="14" />
              {{ settings.t('tools.ndefRead') }}
            </button>
          </div>
        </div>
      </section>

      <!-- 7. Calypso Inspector -->
      <section class="panel tool-card">
        <div class="panel-head">
          <h2 class="panel-title">
            <CreditCard :size="15" />
            {{ settings.t('tools.calypsoTitle') }}
          </h2>
          <button
            v-if="calypsoState"
            class="btn btn--ghost btn--sm"
            @click="openRaw(settings.t('tools.calypsoTitle'), calypsoState.command, calypsoState.output)"
          >
            <FileText :size="13" />
            {{ settings.t('card.rawLog') }}
          </button>
        </div>
        <div class="panel-body tool-body">
          <p class="tool-desc">{{ settings.t('tools.calypsoDesc') }}</p>
          <div v-if="calypsoState" class="tool-result">
            <div v-if="calypsoState.rows.length" class="kv-list">
              <div v-for="row in calypsoState.rows" :key="row.label" class="kv-row">
                <span>{{ row.label }}</span>
                <strong class="mono">{{ row.value }}</strong>
              </div>
            </div>
            <p v-else class="empty-note">{{ settings.t('scan.noCardTitle') }}</p>
          </div>
          <div class="tool-actions">
            <button
              class="btn btn--primary"
              :disabled="hardwareBusy"
              @click="runCalypso(false)"
            >
              <span v-if="activeTool === 'calypso'" class="spinner spinner--sm" />
              <CreditCard v-else :size="14" />
              {{ settings.t('tools.calypsoRead') }}
            </button>
            <button
              class="btn btn--outline"
              :disabled="hardwareBusy"
              @click="runCalypso(true)"
            >
              {{ settings.t('card.calypsoDump') }}
            </button>
          </div>
        </div>
      </section>

      <!-- 8. PM5 BWM Wireless & Standalone -->
      <section class="panel tool-card">
        <div class="panel-head">
          <h2 class="panel-title">
            <Wifi :size="15" />
            {{ settings.t('tools.bwmTitle') }}
          </h2>
          <button
            v-if="bwmState"
            class="btn btn--ghost btn--sm"
            @click="openRaw(settings.t('tools.bwmTitle'), bwmState.command, bwmState.output)"
          >
            <FileText :size="13" />
            {{ settings.t('card.rawLog') }}
          </button>
        </div>
        <div class="panel-body tool-body">
          <p class="tool-desc">{{ settings.t('tools.bwmDesc') }}</p>

          <div v-if="bwmState && !bwmState.supported" class="bwm-unsupported">
            <Activity :size="15" />
            <span>{{ settings.t('tools.bwmPm5Only') }}</span>
          </div>

          <template v-else-if="bwmState?.info">
            <div class="kv-list">
              <div class="kv-row">
                <span>{{ settings.t('tools.bwmWifi') }}</span>
                <strong class="mono">
                  {{ [bwmState.info.wifiState, bwmState.info.wifiIp].filter(Boolean).join(' · ') || '—' }}
                </strong>
              </div>
              <div class="kv-row">
                <span>{{ settings.t('tools.bwmBle') }}</span>
                <strong class="mono">
                  {{
                    bwmState.info.bleEnabled === undefined
                      ? bwmState.info.bleName || '—'
                      : [bwmState.info.bleEnabled ? 'On' : 'Off', bwmState.info.bleName].filter(Boolean).join(' · ')
                  }}
                </strong>
              </div>
              <div class="kv-row">
                <span>{{ settings.t('tools.bwmIdle') }}</span>
                <strong class="mono">{{ formatIdleTimeout(bwmState.info.idleTimeoutSec) }}</strong>
              </div>
              <div class="kv-row">
                <span>{{ settings.t('tools.bwmPowerSave') }}</span>
                <strong class="mono">
                  {{
                    bwmState.info.powerSave === null || bwmState.info.powerSave === undefined
                      ? '—'
                      : bwmState.info.powerSave
                        ? 'On'
                        : 'Off'
                  }}
                </strong>
              </div>
            </div>

            <div class="bwm-controls">
              <div class="bwm-btn-group">
                <button
                  class="btn btn--outline btn--sm"
                  :disabled="hardwareBusy"
                  @click="runBwmToggle('pm5 bwm wifi on')"
                >
                  <Wifi :size="13" />Wi-Fi On
                </button>
                <button
                  class="btn btn--outline btn--sm"
                  :disabled="hardwareBusy"
                  @click="runBwmToggle('pm5 bwm wifi off')"
                >
                  Wi-Fi Off
                </button>
              </div>
              <div class="bwm-btn-group">
                <button
                  class="btn btn--outline btn--sm"
                  :disabled="hardwareBusy"
                  @click="runBwmToggle('pm5 bwm ble on')"
                >
                  <Bluetooth :size="13" />BLE On
                </button>
                <button
                  class="btn btn--outline btn--sm"
                  :disabled="hardwareBusy"
                  @click="runBwmToggle('pm5 bwm ble off')"
                >
                  BLE Off
                </button>
              </div>
              <div class="bwm-btn-group">
                <button
                  class="btn btn--outline btn--sm"
                  :disabled="hardwareBusy"
                  @click="runBwmToggle('pm5 bwm powersave --on')"
                >
                  <Zap :size="13" />Power Save On
                </button>
                <button
                  class="btn btn--outline btn--sm"
                  :disabled="hardwareBusy"
                  @click="runBwmToggle('pm5 bwm powersave --off')"
                >
                  Power Save Off
                </button>
              </div>
            </div>
          </template>

          <div class="tool-actions">
            <button
              class="btn btn--primary"
              :disabled="hardwareBusy"
              @click="refreshBwm"
            >
              <RefreshCw :size="14" :class="{ spinning: activeTool === 'bwm' }" />
              {{ settings.t('common.refresh') }}
            </button>
            <button
              class="btn btn--outline"
              :disabled="hardwareBusy"
              @click="promptStandalone"
            >
              <Activity :size="14" />
              {{ settings.t('tools.bwmStandalone') }}
            </button>
          </div>
        </div>
      </section>
    </div>

    <!-- T5577 Wipe Confirmation Modal -->
    <Modal
      :open="wipeConfirmOpen"
      :title="settings.t('tools.t5577WipeConfirmTitle')"
      @close="wipeConfirmOpen = false"
    >
      <p class="confirm-copy">{{ settings.t('tools.t5577WipeConfirmBody') }}</p>
      <template #foot>
        <button class="btn btn--outline" @click="wipeConfirmOpen = false">
          {{ settings.t('common.cancel') }}
        </button>
        <button class="btn btn--danger" @click="confirmT5577Wipe">
          <Trash2 :size="14" />
          {{ settings.t('tools.t5577Wipe') }}
        </button>
      </template>
    </Modal>

    <!-- Standalone Mode Confirmation Modal -->
    <Modal
      :open="standaloneConfirmOpen"
      :title="settings.t('tools.bwmStandalone')"
      @close="standaloneConfirmOpen = false"
    >
      <p class="confirm-copy">{{ settings.t('rf.stopHint') }}</p>
      <template #foot>
        <button class="btn btn--outline" @click="standaloneConfirmOpen = false">
          {{ settings.t('common.cancel') }}
        </button>
        <button class="btn btn--primary" @click="confirmStandalone">
          <Activity :size="14" />
          {{ settings.t('common.confirm') }}
        </button>
      </template>
    </Modal>

    <!-- Shared Raw Output Drawer -->
    <RawOutputDrawer
      :open="rawDrawer.open"
      :title="rawDrawer.title"
      :command="rawDrawer.command"
      :output="rawDrawer.output"
      @close="rawDrawer.open = false"
    />
  </div>
</template>

<style scoped>
.tools-page {
  padding-bottom: 48px;
}

.spinning {
  animation: spin 0.9s linear infinite;
}

.tools-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  align-items: start;
}

.tool-card {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.tool-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.tool-desc {
  font-size: 12.5px;
  line-height: 1.5;
  color: var(--muted);
}

.pill-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.pill-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 32px;
  padding: 0 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-pill);
  background: var(--panel-inset);
  color: var(--muted);
  font-size: 12px;
  font-weight: 500;
  transition:
    border-color var(--transition),
    background var(--transition),
    color var(--transition);
}

.pill-btn:hover {
  border-color: var(--border-strong);
  color: var(--text);
}

.pill-btn--active {
  border-color: var(--border-accent);
  background: var(--accent-dim);
  color: var(--accent);
}

.mfkey-inputs {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 10px;
  align-items: end;
}

.tool-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 2px;
}

.tool-result {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel-inset);
}

.result-block {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.badge-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.result-meta {
  font-size: 11.5px;
  color: var(--text-soft);
}

.empty-note {
  font-size: 12px;
  color: var(--muted);
}

.tune-bars {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel-inset);
}

.tune-section {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.tune-section__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
  color: var(--text);
}

.meter-row {
  display: grid;
  grid-template-columns: minmax(78px, auto) minmax(0, 1fr) 64px;
  align-items: center;
  gap: 8px;
}

.meter-row__label {
  font-size: 11px;
  color: var(--muted);
}

.meter-row__val {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--text-soft);
  text-align: right;
}

.meter-track {
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--panel-strong);
  overflow: hidden;
}

.meter-fill {
  display: block;
  height: 100%;
  border-radius: inherit;
  transition: width 260ms var(--ease-out);
}

.meter-fill--success {
  background: var(--success);
}

.meter-fill--warning {
  background: var(--warning);
}

.meter-fill--danger {
  background: var(--danger);
}

.ndef-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.ndef-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.ndef-item__main {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  flex: 1;
}

.ndef-item__val {
  font-size: 12px;
  color: var(--text);
  word-break: break-all;
}

.ndef-item__actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex: none;
}

.kv-list {
  display: flex;
  flex-direction: column;
  padding: 2px 10px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel-inset);
}

.kv-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding: 6px 0;
  border-bottom: 1px solid var(--border);
}

.kv-row:last-child {
  border-bottom: 0;
}

.kv-row > span {
  font-size: 12px;
  color: var(--muted);
  flex: none;
}

.kv-row > strong {
  font-size: 12px;
  font-weight: 500;
  color: var(--text-soft);
  text-align: right;
  word-break: break-word;
}

.bwm-unsupported {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel-inset);
  color: var(--muted);
  font-size: 12px;
}

.bwm-controls {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.bwm-btn-group {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.confirm-copy {
  font-size: 13px;
  line-height: 1.55;
  color: var(--muted);
}

@media (max-width: 860px) {
  .tools-grid {
    grid-template-columns: 1fr;
  }

  .mfkey-inputs {
    grid-template-columns: 1fr;
  }

  .pill-btn {
    min-height: 44px;
    padding: 0 14px;
    font-size: 13px;
  }

  .tool-actions .btn,
  .bwm-btn-group .btn {
    min-height: 44px;
    flex: 1 1 auto;
  }
}

@media (max-width: 640px) {
  .tools-page {
    padding-bottom: calc(76px + env(safe-area-inset-bottom));
  }
}
</style>
