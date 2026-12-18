<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  AlertTriangle,
  CheckCircle2,
  FileCode2,
  Loader2,
  RefreshCw,
  Search,
  ShieldAlert,
  Terminal,
  XCircle,
} from 'lucide-vue-next'
import Modal from './Modal.vue'
import RawOutputDrawer from './RawOutputDrawer.vue'
import {
  parseHf14aInfo,
  parseHfSearch,
  parseLfSearch,
  parseLfT55xxDetect,
  type BlankInfo,
  type CardSummary,
} from '@/parsers'
import * as pm3Runner from '@/services/pm3Runner'
import { useAuthGuard } from '@/composables/useAuthGuard'
import { useConnectionStore } from '@/stores/connection'
import { useSettingsStore } from '@/stores/settings'
import { useToastStore } from '@/stores/toast'
import { errorMessage } from '@/utils/format'

const props = defineProps<{
  open: boolean
  source: CardSummary | null
}>()

const emit = defineEmits<{
  close: []
}>()

const settings = useSettingsStore()
const connection = useConnectionStore()
const toast = useToastStore()
const authGuard = useAuthGuard()

type WizardPhase = 'idle' | 'detecting' | 'writing' | 'verifying'
type VerifyState = 'none' | 'match' | 'mismatch'

const phase = ref<WizardPhase>('idle')
const blank = ref<BlankInfo | null>(null)
const detectError = ref('')
const overrideConfirm = ref(false)
const verifyAfterWrite = ref(true)
const writeDone = ref(false)
const writeError = ref('')
const verifyState = ref<VerifyState>('none')
const verifiedSummary = ref<CardSummary | null>(null)

const rawDrawerOpen = ref(false)
const rawOutput = ref('')
const lastCommand = ref('')

const isBusy = computed(() => phase.value !== 'idle')

function resetState() {
  phase.value = 'idle'
  blank.value = null
  detectError.value = ''
  overrideConfirm.value = false
  verifyAfterWrite.value = true
  writeDone.value = false
  writeError.value = ''
  verifyState.value = 'none'
  verifiedSummary.value = null
  rawDrawerOpen.value = false
  rawOutput.value = ''
  lastCommand.value = ''
}

watch(
  () => [props.open, props.source] as const,
  ([isOpen]) => {
    if (isOpen) resetState()
  },
)

function normalizeHex(value: string | undefined): string {
  return (value ?? '').replace(/[^0-9A-Fa-f]/g, '').toUpperCase()
}

const sourceDisplayId = computed(() => {
  const s = props.source
  if (!s) return '—'
  if (s.fc && s.cn) return `FC ${s.fc} · CN ${s.cn}`
  return s.uid || s.rawHex || '—'
})

const writeCommand = computed<string | null>(() => {
  const s = props.source
  if (!s) return null
  const cleanUid = normalizeHex(s.uid)
  const cleanRaw = normalizeHex(s.rawHex)

  switch (s.protocol) {
    case 'em410x': {
      const id = cleanRaw || cleanUid
      return id ? `lf em 410x clone --id ${id}` : null
    }
    case 'hid': {
      if (cleanRaw) return `lf hid clone -r ${cleanRaw}`
      if (s.fc && s.cn) return `lf hid clone -w H10301 --fc ${s.fc} --cn ${s.cn}`
      return null
    }
    case 'mfc': {
      if (s.dumpFile) {
        if (blank.value?.magicGen === 'gen1a') {
          return `hf mf cload -f ${s.dumpFile}`
        }
        return `hf mf restore -f ${s.dumpFile} --uid`
      }
      return cleanUid ? `hf mf csetuid -u ${cleanUid}` : null
    }
    case 'mfu': {
      if (s.dumpFile) return `hf mfu cload -f ${s.dumpFile}`
      return null
    }
    default:
      return null
  }
})

const needsOverride = computed(() => {
  if (!blank.value) return false
  return !blank.value.writable || Boolean(blank.value.passwordProtected)
})

const canWrite = computed(() => {
  if (isBusy.value || !props.source || !blank.value || !writeCommand.value) return false
  if (needsOverride.value && !overrideConfirm.value) return false
  return true
})

function appendLog(command: string, output: string) {
  lastCommand.value = command
  const entry = `> ${command}\n${output}`.trim()
  rawOutput.value = rawOutput.value ? `${rawOutput.value}\n\n${entry}` : entry
}

async function detectBlank() {
  if (!props.source || isBusy.value) return
  if (!connection.isConnected) {
    toast.warning(settings.t('scan.connectFirst'))
    return
  }

  phase.value = 'detecting'
  detectError.value = ''
  blank.value = null
  overrideConfirm.value = false
  writeDone.value = false
  writeError.value = ''
  verifyState.value = 'none'
  verifiedSummary.value = null

  const cmd = props.source.band === 'lf' ? 'lf t55xx detect' : 'hf 14a info'
  try {
    const res = await pm3Runner.runCommand(cmd, 25000)
    appendLog(cmd, res.output)
    const parsed =
      props.source.band === 'lf' ? parseLfT55xxDetect(res.output) : parseHf14aInfo(res.output)
    if (!parsed.ok || !parsed.data) {
      detectError.value = parsed.warnings[0] || settings.t('scan.noCardTitle')
      return
    }
    blank.value = parsed.data
  } catch (err) {
    detectError.value = errorMessage(err)
  } finally {
    phase.value = 'idle'
  }
}

function doesVerifiedMatch(source: CardSummary, verified: CardSummary): boolean {
  if (source.protocol === 'hid') {
    if (source.fc && source.cn && verified.fc && verified.cn) {
      return source.fc === verified.fc && source.cn === verified.cn
    }
    const srcRaw = normalizeHex(source.rawHex)
    const verRaw = normalizeHex(verified.rawHex)
    if (srcRaw && verRaw) return srcRaw === verRaw
  }

  const srcId = normalizeHex(source.uid || source.rawHex)
  const verId = normalizeHex(verified.uid || verified.rawHex)
  if (!srcId || !verId) return false
  return srcId === verId
}

async function writeToTag() {
  if (!canWrite.value || !props.source || !writeCommand.value) return
  if (!connection.isConnected) {
    toast.warning(settings.t('scan.connectFirst'))
    return
  }

  const cmd = writeCommand.value
  const allowed = await authGuard.requestAuthorization(cmd)
  if (!allowed) return

  phase.value = 'writing'
  writeDone.value = false
  writeError.value = ''
  verifyState.value = 'none'
  verifiedSummary.value = null

  try {
    const writeRes = await pm3Runner.runCommand(cmd, 60000)
    appendLog(cmd, writeRes.output)
    if (writeRes.status !== 0 && /error|failed|cannot|could not/i.test(writeRes.output)) {
      writeError.value = writeRes.output.trim() || `Command failed: ${cmd}`
      return
    }
    writeDone.value = true

    if (verifyAfterWrite.value) {
      phase.value = 'verifying'
      const verifyCmd = props.source.band === 'lf' ? 'lf search' : 'hf search'
      const verifyRes = await pm3Runner.runCommand(verifyCmd, 25000)
      appendLog(verifyCmd, verifyRes.output)
      const parsed =
        props.source.band === 'lf' ? parseLfSearch(verifyRes.output) : parseHfSearch(verifyRes.output)
      if (parsed.ok && parsed.data) {
        verifiedSummary.value = parsed.data
        verifyState.value = doesVerifiedMatch(props.source, parsed.data) ? 'match' : 'mismatch'
      } else {
        verifyState.value = 'mismatch'
      }
    }
  } catch (err) {
    writeError.value = errorMessage(err)
  } finally {
    phase.value = 'idle'
  }
}
</script>

<template>
  <Modal :open="open" :title="settings.t('clone.title')" wide @close="emit('close')">
    <div v-if="source" class="clone-wizard">
      <!-- Source card summary -->
      <section class="clone-card panel">
        <div class="clone-card__label">{{ settings.t('clone.sourceCard') }}</div>
        <div class="clone-card__row">
          <div class="clone-card__badges">
            <span class="badge badge--accent">{{ source.protocolLabel }}</span>
            <span class="badge">{{ source.band.toUpperCase() }}</span>
            <span v-if="source.dumpFile" class="badge badge--success">
              {{ settings.t('card.dumpReady') }}
            </span>
          </div>
          <code class="clone-card__id mono">{{ sourceDisplayId }}</code>
        </div>
        <div v-if="source.dumpFile" class="clone-card__file mono muted truncate">
          {{ source.dumpFile }}
        </div>
      </section>

      <!-- Unsupported card type -->
      <div v-if="!writeCommand" class="callout callout--danger">
        <XCircle :size="18" class="callout__icon" />
        <div class="callout__content">
          <div class="callout__title">{{ settings.t('clone.unsupported') }}</div>
        </div>
      </div>

      <template v-else>
        <!-- Step 1: Target blank detection -->
        <section class="clone-step">
          <div class="clone-step__head">
            <span class="clone-step__num">1</span>
            <h3 class="clone-step__title">{{ settings.t('clone.targetBlank') }}</h3>
          </div>

          <p v-if="!blank && !detectError" class="clone-hint">
            {{ settings.t('clone.placeBlank') }}
          </p>

          <div class="clone-detect-actions">
            <button
              class="btn"
              :class="blank ? 'btn--outline' : 'btn--primary'"
              :disabled="isBusy"
              @click="detectBlank"
            >
              <Loader2 v-if="phase === 'detecting'" :size="15" class="spinning" />
              <RefreshCw v-else-if="blank" :size="15" />
              <Search v-else :size="15" />
              {{
                phase === 'detecting'
                  ? settings.t('clone.detecting')
                  : blank
                    ? settings.t('clone.redetect')
                    : settings.t('clone.detectBlank')
              }}
            </button>
          </div>

          <div v-if="detectError" class="callout callout--warning">
            <AlertTriangle :size="18" class="callout__icon" />
            <div class="callout__content">
              <div class="callout__title">{{ detectError }}</div>
              <p class="callout__body">{{ settings.t('scan.noCardBody') }}</p>
            </div>
          </div>
        </section>

        <!-- Step 2: Blank info, safety warnings & write command -->
        <section v-if="blank" class="clone-step">
          <div class="clone-step__head">
            <span class="clone-step__num">2</span>
            <h3 class="clone-step__title">{{ settings.t('clone.method') }}</h3>
            <span
              v-if="blank.writable && !blank.passwordProtected"
              class="badge badge--success clone-step__status"
            >
              {{ settings.t('clone.blankDetected') }}
            </span>
          </div>

          <div class="blank-grid">
            <div class="blank-kv">
              <span class="blank-kv__k">Chip</span>
              <span class="blank-kv__v">{{ blank.chipLabel }}</span>
            </div>
            <div v-if="blank.currentUid" class="blank-kv">
              <span class="blank-kv__k">{{ settings.t('card.uid') }}</span>
              <span class="blank-kv__v mono">{{ blank.currentUid }}</span>
            </div>
            <div class="blank-kv">
              <span class="blank-kv__k">{{ settings.t('clone.writable') }}</span>
              <span class="blank-kv__v">
                <span class="badge" :class="blank.writable ? 'badge--success' : 'badge--danger'">
                  {{ blank.writable ? 'Yes' : 'No' }}
                </span>
              </span>
            </div>
            <div v-if="blank.passwordProtected !== undefined" class="blank-kv">
              <span class="blank-kv__k">Password</span>
              <span class="blank-kv__v">
                <span
                  class="badge"
                  :class="blank.passwordProtected ? 'badge--danger' : 'badge--neutral'"
                >
                  {{ blank.passwordProtected ? 'Locked' : 'None' }}
                </span>
              </span>
            </div>
          </div>

          <!-- Non-blank or password-locked warning -->
          <div
            v-if="needsOverride"
            class="callout"
            :class="blank.passwordProtected ? 'callout--danger' : 'callout--warning'"
          >
            <ShieldAlert :size="18" class="callout__icon" />
            <div class="callout__content">
              <div class="callout__title">{{ settings.t('clone.notBlankTitle') }}</div>
              <p class="callout__body">
                {{
                  blank.passwordProtected
                    ? settings.t('clone.passwordLockedBody')
                    : settings.t('clone.notBlankBody')
                }}
              </p>
              <label class="override-check">
                <input v-model="overrideConfirm" type="checkbox" />
                <span>{{ settings.t('clone.overrideConfirm') }}</span>
              </label>
            </div>
          </div>

          <div class="cmd-box mono">
            <Terminal :size="14" class="cmd-box__icon" />
            <span class="cmd-box__text">{{ writeCommand }}</span>
          </div>
        </section>

        <!-- Step 3: Verify toggle & status -->
        <section v-if="blank" class="clone-step">
          <div class="clone-step__head">
            <span class="clone-step__num">3</span>
            <h3 class="clone-step__title">{{ settings.t('clone.verifyAfterWrite') }}</h3>
          </div>

          <button
            type="button"
            class="verify-row"
            role="switch"
            :aria-checked="verifyAfterWrite"
            :disabled="isBusy"
            @click="verifyAfterWrite = !verifyAfterWrite"
          >
            <span>{{ settings.t('clone.verifyAfterWrite') }}</span>
            <span class="switch" :class="{ 'switch--on': verifyAfterWrite }" />
          </button>

          <div v-if="writeError" class="callout callout--danger">
            <XCircle :size="18" class="callout__icon" />
            <div class="callout__content">
              <div class="callout__title">{{ settings.t('common.error') }}</div>
              <p class="callout__body mono">{{ writeError }}</p>
            </div>
          </div>

          <div v-if="verifyState === 'match'" class="verify-banner verify-banner--ok">
            <CheckCircle2 :size="18" />
            <span>{{ settings.t('clone.verifiedMatch') }}</span>
          </div>
          <div v-else-if="verifyState === 'mismatch'" class="verify-banner verify-banner--bad">
            <AlertTriangle :size="18" />
            <span>{{ settings.t('clone.verifyMismatch') }}</span>
          </div>
          <div
            v-else-if="writeDone && !verifyAfterWrite"
            class="verify-banner verify-banner--ok"
          >
            <CheckCircle2 :size="18" />
            <span>{{ settings.t('rf.done') }}</span>
          </div>
        </section>
      </template>
    </div>

    <template #foot>
      <button v-if="rawOutput" class="btn btn--outline" @click="rawDrawerOpen = true">
        <FileCode2 :size="15" />
        {{ settings.t('card.rawLog') }}
      </button>
      <button class="btn btn--outline" :disabled="isBusy" @click="emit('close')">
        {{ settings.t('common.close') }}
      </button>
      <button
        v-if="writeCommand && blank"
        class="btn btn--primary"
        :disabled="!canWrite"
        @click="writeToTag"
      >
        <Loader2 v-if="phase === 'writing' || phase === 'verifying'" :size="15" class="spinning" />
        {{
          phase === 'writing'
            ? settings.t('clone.writing')
            : phase === 'verifying'
              ? settings.t('clone.verifying')
              : settings.t('clone.writeNow')
        }}
      </button>
    </template>
  </Modal>

  <RawOutputDrawer
    :open="rawDrawerOpen"
    :command="lastCommand"
    :output="rawOutput"
    @close="rawDrawerOpen = false"
  />
</template>

<style scoped>
.clone-wizard {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.clone-card {
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  background: var(--panel-inset);
}

.clone-card__label {
  font-size: 11px;
  font-weight: 600;
  text-transform: uppercase;
  letter-spacing: 0.04em;
  color: var(--muted);
}

.clone-card__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.clone-card__badges {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.clone-card__id {
  font-size: 13px;
  font-weight: 600;
  color: var(--text);
}

.clone-card__file {
  font-size: 11.5px;
}

.clone-step {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding-top: 4px;
}

.clone-step__head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.clone-step__num {
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  background: var(--accent-dim);
  color: var(--accent);
  font-size: 11.5px;
  font-weight: 700;
  flex: none;
}

.clone-step__title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text);
}

.clone-step__status {
  margin-left: auto;
}

.clone-hint {
  font-size: 12.5px;
  color: var(--muted);
  line-height: 1.5;
}

.clone-detect-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.clone-detect-actions .btn {
  min-height: var(--touch-min);
}

.blank-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel-inset);
}

.blank-kv {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.blank-kv__k {
  font-size: 11px;
  color: var(--muted);
}

.blank-kv__v {
  font-size: 12.5px;
  font-weight: 500;
  color: var(--text);
}

.callout {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 12px;
  border-radius: var(--radius-md);
  border: 1px solid var(--border-strong);
  font-size: 12.5px;
  line-height: 1.5;
}

.callout--warning {
  background: var(--warning-dim);
  border-color: rgba(211, 160, 79, 0.4);
}

.callout--warning .callout__icon {
  color: var(--warning);
}

.callout--danger {
  background: var(--danger-dim);
  border-color: rgba(224, 108, 117, 0.4);
}

.callout--danger .callout__icon {
  color: var(--danger);
}

.callout__icon {
  flex: none;
  margin-top: 2px;
}

.callout__content {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  flex: 1;
}

.callout__title {
  font-weight: 600;
  color: var(--text);
}

.callout__body {
  color: var(--text-soft);
  word-break: break-word;
}

.override-check {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: var(--touch-min);
  padding: 6px 8px;
  margin-top: 4px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border);
  background: var(--panel);
  color: var(--text);
  cursor: pointer;
}

.override-check input {
  width: 18px;
  height: 18px;
  accent-color: var(--accent);
  flex: none;
}

.cmd-box {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--bg-deep);
  color: var(--text-soft);
  word-break: break-all;
}

.cmd-box__icon {
  color: var(--accent);
  flex: none;
}

.verify-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
  min-height: var(--touch-min);
  padding: 8px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--panel-inset);
  color: var(--text);
  font-size: 13px;
  text-align: left;
}

.verify-banner {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border-radius: var(--radius-md);
  font-size: 12.5px;
  font-weight: 600;
}

.verify-banner--ok {
  background: rgba(90, 171, 132, 0.14);
  border: 1px solid rgba(90, 171, 132, 0.35);
  color: var(--success);
}

.verify-banner--bad {
  background: var(--danger-dim);
  border: 1px solid rgba(224, 108, 117, 0.4);
  color: var(--danger);
}

.spinning {
  animation: spin 0.8s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
