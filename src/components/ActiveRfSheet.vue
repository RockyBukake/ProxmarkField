<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import {
  AlertTriangle,
  Copy,
  FileCode2,
  KeyRound,
  Loader2,
  Lock,
  Radio,
  Save,
  Square,
} from 'lucide-vue-next'
import Modal from './Modal.vue'
import RawOutputDrawer from './RawOutputDrawer.vue'
import { useRfSessionStore } from '@/stores/rfSession'
import { useSettingsStore } from '@/stores/settings'
import { useToastStore } from '@/stores/toast'
import { copyText, errorMessage, formatDuration } from '@/utils/format'

const rfSession = useRfSessionStore()
const settings = useSettingsStore()
const toast = useToastStore()

const logRef = ref<HTMLElement | null>(null)
const traceName = ref('')
const savingTrace = ref(false)
const traceSaved = ref(false)
const rawDrawerOpen = ref(false)

const active = computed(() => rfSession.active)

const modeTitle = computed(() => {
  const kind = active.value?.kind
  if (kind === 'emulate') return settings.t('rf.emulating')
  if (kind === 'sniff') return settings.t('rf.sniffing')
  if (kind === 'mfkey32') return settings.t('rf.mfkey32')
  return settings.t('rf.autopwn')
})

watch(
  () => active.value?.startedAt,
  (startedAt) => {
    rawDrawerOpen.value = false
    traceSaved.value = false
    if (startedAt && active.value?.kind === 'sniff') {
      const stamp = new Date(startedAt).toISOString().slice(0, 16).replace(/[:T]/g, '-')
      traceName.value = `trace-${stamp}`
    } else {
      traceName.value = ''
    }
  },
)

watch(
  () => active.value?.events.length,
  async () => {
    await nextTick()
    if (logRef.value) {
      logRef.value.scrollTop = logRef.value.scrollHeight
    }
  },
)

function onModalClose() {
  if (!active.value || active.value.finished) {
    rfSession.dismiss()
  } else {
    rfSession.sheetOpen = false
  }
}

async function copyRecoveredKeys() {
  const keys = active.value?.recoveredKeys ?? []
  if (!keys.length) return
  try {
    await copyText(keys.join('\n'))
    toast.success(settings.t('toast.copied'))
  } catch {
    toast.error(settings.t('toast.copyFailed'))
  }
}

async function onSaveTrace() {
  if (!active.value || savingTrace.value) return
  savingTrace.value = true
  try {
    await rfSession.saveTrace(traceName.value)
    traceSaved.value = true
    toast.success(settings.t('rf.traceSaved'))
  } catch (err) {
    toast.error(settings.t('common.error'), errorMessage(err))
  } finally {
    savingTrace.value = false
  }
}
</script>

<template>
  <Modal
    :open="rfSession.sheetOpen && Boolean(active)"
    wide
    :close-on-backdrop="active?.finished ?? true"
    :close-on-escape="active?.finished ?? true"
    @close="onModalClose"
  >
    <template #head>
      <div class="rf-head">
        <div class="rf-head__title-row">
          <span
            class="status-dot"
            :class="
              active?.finished
                ? active.error
                  ? 'status-dot--error'
                  : 'status-dot--online'
                : 'status-dot--busy status-dot--pulse'
            "
          />
          <Radio :size="16" class="rf-head__icon" :class="{ 'rf-head__icon--live': active && !active.finished }" />
          <h2 class="modal__title">{{ modeTitle }}</h2>
          <span v-if="active?.finished" class="badge badge--success">
            {{ settings.t('rf.done') }}
          </span>
          <span v-if="active?.wakeLocked" class="badge badge--accent rf-head__wake">
            <Lock :size="11" />
            {{ settings.t('rf.wakeLockOn') }}
          </span>
        </div>
        <p v-if="active?.title || active?.subtitle" class="modal__subtitle mono">
          {{ [active?.title, active?.subtitle].filter(Boolean).join(' · ') }}
        </p>
      </div>
    </template>

    <div v-if="active" class="rf-body">
      <!-- Metrics row -->
      <div class="rf-metrics">
        <div class="rf-metric">
          <span class="rf-metric__label">{{ settings.t('rf.elapsed') }}</span>
          <span class="rf-metric__value mono">{{ formatDuration(rfSession.elapsedSeconds) }}</span>
        </div>
        <div class="rf-metric">
          <span class="rf-metric__label">{{ settings.t('rf.hits') }}</span>
          <span class="rf-metric__value mono">{{ active.hits }}</span>
        </div>
        <div class="rf-metric">
          <span class="rf-metric__label">{{ settings.t('rf.keysRecovered') }}</span>
          <span class="rf-metric__value mono">{{ active.recoveredKeys.length }}</span>
        </div>
      </div>

      <!-- Error banner -->
      <div v-if="active.error" class="rf-error">
        <AlertTriangle :size="16" class="rf-error__icon" />
        <span class="mono">{{ active.error }}</span>
      </div>

      <!-- Recovered keys -->
      <section v-if="active.recoveredKeys.length > 0" class="rf-keys">
        <div class="rf-keys__head">
          <span class="rf-keys__title">
            <KeyRound :size="14" />
            {{ settings.t('rf.keysRecovered') }}
          </span>
          <button class="btn btn--outline btn--sm" @click="copyRecoveredKeys">
            <Copy :size="13" />
            {{ settings.t('common.copy') }}
          </button>
        </div>
        <div class="rf-keys__list">
          <code v-for="key in active.recoveredKeys" :key="key" class="badge badge--accent mono rf-key-badge">
            {{ key }}
          </code>
        </div>
      </section>

      <!-- Live event log -->
      <section class="rf-log-wrap">
        <div class="rf-log-label">{{ settings.t('rf.liveLog') }}</div>
        <div ref="logRef" class="rf-log mono scroll-area">
          <div v-if="!active.events.length" class="muted">—</div>
          <div v-for="(line, idx) in active.events" :key="idx" class="rf-log__line">
            {{ line }}
          </div>
        </div>
        <p v-if="!active.finished" class="rf-hint">
          {{ settings.t('rf.stopHint') }}
        </p>
      </section>

      <!-- Sniff save trace inline bar when finished -->
      <section v-if="active.finished && active.kind === 'sniff'" class="rf-trace-save">
        <input
          v-model="traceName"
          type="text"
          class="input input--mono"
          :placeholder="settings.t('rf.traceName')"
          :disabled="savingTrace"
        />
        <button
          class="btn btn--primary rf-trace-save__btn"
          :disabled="savingTrace"
          @click="onSaveTrace"
        >
          <Loader2 v-if="savingTrace" :size="15" class="spinning" />
          <Save v-else :size="15" />
          {{ traceSaved ? settings.t('rf.traceSaved') : settings.t('rf.saveTrace') }}
        </button>
      </section>
    </div>

    <template v-if="active" #foot>
      <button
        v-if="!active.finished"
        class="btn btn--danger rf-stop-btn"
        :disabled="active.stopping"
        @click="rfSession.stop()"
      >
        <Loader2 v-if="active.stopping" :size="18" class="spinning" />
        <Square v-else :size="16" fill="currentColor" />
        {{ active.stopping ? settings.t('rf.stopping') : settings.t('rf.stop') }}
      </button>
      <template v-else>
        <button class="btn btn--outline" @click="rawDrawerOpen = true">
          <FileCode2 :size="15" />
          {{ settings.t('card.rawLog') }}
        </button>
        <button class="btn btn--primary" @click="rfSession.dismiss()">
          {{ settings.t('rf.dismiss') }}
        </button>
      </template>
    </template>
  </Modal>

  <RawOutputDrawer
    :open="rawDrawerOpen"
    :command="active?.command"
    :output="active?.rawOutput ?? ''"
    @close="rawDrawerOpen = false"
  />
</template>

<style scoped>
.rf-head {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  flex: 1;
}

.rf-head__title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.rf-head__icon {
  color: var(--muted);
  flex: none;
}

.rf-head__icon--live {
  color: var(--warning);
}

.rf-head__wake {
  gap: 4px;
}

.rf-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.rf-metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.rf-metric {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel-inset);
}

.rf-metric__label {
  font-size: 11px;
  color: var(--muted);
}

.rf-metric__value {
  font-size: 16px;
  font-weight: 600;
  color: var(--text);
}

.rf-error {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid rgba(224, 108, 117, 0.4);
  border-radius: var(--radius-md);
  background: var(--danger-dim);
  color: var(--danger);
  font-size: 12px;
  word-break: break-word;
}

.rf-error__icon {
  flex: none;
  margin-top: 2px;
}

.rf-keys {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel-inset);
}

.rf-keys__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.rf-keys__title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 600;
  color: var(--text-soft);
}

.rf-keys__list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.rf-key-badge {
  height: auto;
  padding: 4px 8px;
  font-size: 12px;
}

.rf-log-wrap {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.rf-log-label {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--muted);
}

.rf-log {
  min-height: 140px;
  max-height: 240px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--bg-deep);
  color: var(--text-soft);
  font-size: 11.5px;
  line-height: 1.55;
  word-break: break-word;
}

.rf-log__line + .rf-log__line {
  margin-top: 2px;
}

.rf-hint {
  font-size: 12px;
  color: var(--muted);
  line-height: 1.45;
}

.rf-trace-save {
  display: flex;
  align-items: center;
  gap: 8px;
}

.rf-trace-save .input {
  flex: 1;
  min-width: 0;
  min-height: var(--touch-min);
}

.rf-trace-save__btn {
  min-height: var(--touch-min);
  flex: none;
}

.rf-stop-btn {
  width: 100%;
  min-height: 52px;
  font-size: 15px;
  font-weight: 700;
  letter-spacing: 0.04em;
  background: var(--danger-dim);
  border-color: var(--danger);
}

.spinning {
  animation: spin 0.8s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

@media (max-width: 640px) {
  .rf-trace-save {
    flex-direction: column;
    align-items: stretch;
  }
}
</style>
