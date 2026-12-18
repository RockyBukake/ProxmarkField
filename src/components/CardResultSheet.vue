<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import {
  AlertTriangle,
  Copy,
  CopyPlus,
  Download,
  FileSearch,
  KeyRound,
  Radio,
  Save,
  ScrollText,
  Share2,
  Trash2,
} from 'lucide-vue-next'
import Modal from './Modal.vue'
import DumpInspectorModal from './DumpInspectorModal.vue'
import RawOutputDrawer from './RawOutputDrawer.vue'
import {
  type CardSummary,
  type PrngStrength,
} from '@/parsers'
import { defaultCardName, type SavedCard, useCardsStore } from '@/stores/cards'
import { useConnectionStore } from '@/stores/connection'
import { usePlatformStore } from '@/stores/platform'
import { useResourcesStore } from '@/stores/resources'
import { buildEmulateCommands, useRfSessionStore } from '@/stores/rfSession'
import { useSettingsStore } from '@/stores/settings'
import { useToastStore } from '@/stores/toast'
import { useAuthGuard } from '@/composables/useAuthGuard'
import * as pm3Runner from '@/services/pm3Runner'
import { shareFile } from '@/services/backend'
import { stripAnsi } from '@/utils/ansi'
import { basename, copyText, errorMessage } from '@/utils/format'

const props = defineProps<{
  open: boolean
  summary: CardSummary | null
  savedCard?: SavedCard | null
  rawOutput?: string
  command?: string
}>()

const emit = defineEmits<{
  close: []
  saved: [card: SavedCard]
  deleted: [id: string]
  clone: [summary: CardSummary]
  emulate: [summary: CardSummary]
}>()

const cards = useCardsStore()
const connection = useConnectionStore()
const platform = usePlatformStore()
const resources = useResourcesStore()
const rfSession = useRfSessionStore()
const settings = useSettingsStore()
const toast = useToastStore()
const authGuard = useAuthGuard()

const localSummary = ref<CardSummary | null>(null)
const localRawOutput = ref('')
const localCommand = ref('')
const cardName = ref('')
const engagement = ref('')
const notes = ref('')
const saving = ref(false)
const dumping = ref(false)
const deleting = ref(false)
const inspectorOpen = ref(false)
const rawDrawerOpen = ref(false)
const deleteConfirmOpen = ref(false)
const savedRecord = ref<SavedCard | null>(null)

const currentSummary = computed(() => localSummary.value ?? props.summary)

const activeSavedCard = computed<SavedCard | null>(() => {
  if (props.savedCard) return props.savedCard
  if (savedRecord.value) return savedRecord.value
  if (!currentSummary.value) return null
  return cards.findBySummary(currentSummary.value)
})

const combinedRawOutput = computed(() => {
  const parts = [props.rawOutput ?? '', localRawOutput.value].filter(Boolean)
  return parts.join('\n\n')
})

const combinedCommand = computed(() => localCommand.value || props.command || '')

const isMfc = computed(() => currentSummary.value?.protocol === 'mfc')
const isCalypso = computed(() => currentSummary.value?.protocol === 'calypso')
const isSimpleDumpProtocol = computed(() =>
  Boolean(
    currentSummary.value &&
      ['mfu', 'iclass', 'iso15693', 't5577'].includes(currentSummary.value.protocol),
  ),
)

const needsMfcResources = computed(
  () => Boolean(isMfc.value && !currentSummary.value?.dumpFile && !resources.installed),
)

const canEmulate = computed(() =>
  Boolean(currentSummary.value && buildEmulateCommands(currentSummary.value)),
)

const identifierRows = computed(() => {
  const s = currentSummary.value
  if (!s) return []
  const rows: Array<{ label: string; value: string; mono?: boolean; copyable?: boolean }> = []
  if (s.uid) rows.push({ label: settings.t('card.uid'), value: s.uid, mono: true, copyable: true })
  if (s.atqa) rows.push({ label: settings.t('card.atqa'), value: s.atqa, mono: true, copyable: true })
  if (s.sak) rows.push({ label: settings.t('card.sak'), value: s.sak, mono: true, copyable: true })
  if (s.fc) rows.push({ label: settings.t('card.fc'), value: s.fc, mono: true, copyable: true })
  if (s.cn) rows.push({ label: settings.t('card.cn'), value: s.cn, mono: true, copyable: true })
  if (s.wiegandFormat) {
    rows.push({ label: settings.t('card.wiegand'), value: s.wiegandFormat, copyable: true })
  }
  if (s.rawHex) {
    rows.push({ label: settings.t('card.rawHex'), value: s.rawHex, mono: true, copyable: true })
  }
  if (s.manufacturer) {
    rows.push({ label: settings.t('card.manufacturer'), value: s.manufacturer, copyable: false })
  }
  if (s.ndefSummary) {
    rows.push({ label: 'NDEF', value: s.ndefSummary, copyable: true })
  }
  return rows
})

function prngLabel(prng: PrngStrength): string {
  switch (prng) {
    case 'weak':
      return settings.t('card.prngWeak')
    case 'hard':
      return settings.t('card.prngHard')
    case 'static':
      return settings.t('card.prngStatic')
  }
}

function prngBadgeClass(prng: PrngStrength): string {
  switch (prng) {
    case 'weak':
      return 'badge--warning'
    case 'hard':
      return 'badge--danger'
    case 'static':
      return 'badge--accent'
  }
}

function extractDumpFilename(output: string): string | undefined {
  const clean = stripAnsi(output)
  const jsonMatches = [...clean.matchAll(/([^\s"'`<>]+\.json)\b/gi)]
  if (jsonMatches.length > 0) {
    return jsonMatches[jsonMatches.length - 1][1]
  }
  const binMatches = [...clean.matchAll(/([^\s"'`<>]+\.(?:bin|eml))\b/gi)]
  if (binMatches.length > 0) {
    return binMatches[binMatches.length - 1][1]
  }
  return undefined
}

function syncFromProps() {
  const s = props.summary ? { ...props.summary } : null
  localSummary.value = s
  localRawOutput.value = ''
  localCommand.value = ''
  inspectorOpen.value = false
  rawDrawerOpen.value = false
  deleteConfirmOpen.value = false

  const existing = props.savedCard ?? (s ? cards.findBySummary(s) : null)
  savedRecord.value = existing
  cardName.value = existing?.name ?? (s ? defaultCardName(s) : '')
  engagement.value = existing?.engagement ?? settings.activeEngagement ?? ''
  notes.value = existing?.notes ?? ''
}

watch(
  [() => props.open, () => props.summary, () => props.savedCard],
  ([isOpen]) => {
    if (!isOpen) return
    syncFromProps()
    if (props.summary?.protocol === 'mfc' && !props.summary.dumpFile) {
      void resources.refreshStatus()
    }
  },
  { immediate: true },
)

function ensureConnected(): boolean {
  if (connection.isConnected) return true
  toast.info(settings.t('scan.connectFirst'))
  connection.quickConnectOpen = true
  return false
}

async function copyField(value: string) {
  try {
    await copyText(value)
    toast.success(settings.t('toast.copied'))
  } catch {
    toast.error(settings.t('toast.copyFailed'))
  }
}

async function downloadResourcesNow() {
  try {
    if (!resources.release) {
      await resources.checkForRelease()
    }
    await resources.install()
  } catch {
    /* error toast handled in store */
  }
}

async function recoverKeys() {
  if (!currentSummary.value || !ensureConnected()) return
  const allowed = await authGuard.requestAuthorization(settings.t('card.recoverKeys'))
  if (!allowed) return
  const target = { ...currentSummary.value }
  emit('close')
  void rfSession.startAutopwn(target)
}

async function runDumpCommand(cmd: string) {
  if (!currentSummary.value || dumping.value || !ensureConnected()) return
  dumping.value = true
  localCommand.value = cmd
  try {
    const res = await pm3Runner.runCommand(cmd, 120000)
    const cleanOut = stripAnsi(res.output)
    localRawOutput.value = localRawOutput.value
      ? `${localRawOutput.value}\n> ${cmd}\n${cleanOut}`
      : `> ${cmd}\n${cleanOut}`

    const dumpFile = extractDumpFilename(cleanOut)
    if (dumpFile) {
      const updated: CardSummary = {
        ...currentSummary.value,
        dumpFile,
      }
      localSummary.value = updated
      const saved = await cards.saveCard(updated, {
        name: cardName.value.trim() || undefined,
        engagement: engagement.value.trim(),
        notes: notes.value,
        rawOutput: combinedRawOutput.value,
      })
      savedRecord.value = saved
      emit('saved', saved)
      toast.success(settings.t('card.dumpReady'), basename(dumpFile))
    } else if (res.status !== 0) {
      toast.error(settings.t('toast.error'), cleanOut.trim() || settings.t('common.error'))
    } else {
      toast.info(settings.t('common.done'))
    }
  } catch (err) {
    toast.error(settings.t('toast.error'), errorMessage(err))
  } finally {
    dumping.value = false
  }
}

function runCalypsoDump() {
  void runDumpCommand('hf calypso dump')
}

function runFullDump() {
  const proto = currentSummary.value?.protocol
  const cmdMap: Record<string, string> = {
    mfu: 'hf mfu dump',
    iclass: 'hf iclass dump',
    iso15693: 'hf 15 dump',
    t5577: 'lf t55xx dump',
  }
  const cmd = proto ? cmdMap[proto] : undefined
  if (cmd) void runDumpCommand(cmd)
}

async function saveOrUpdateCard() {
  if (!currentSummary.value || saving.value) return
  saving.value = true
  try {
    const existing = activeSavedCard.value
    if (existing) {
      await cards.updateCard(existing.id, {
        name: cardName.value,
        engagement: engagement.value,
        notes: notes.value,
        summary: currentSummary.value,
      })
      const updated = cards.cards.find((c) => c.id === existing.id) ?? existing
      savedRecord.value = updated
      if (engagement.value.trim()) {
        settings.setActiveEngagement(engagement.value.trim())
      }
      emit('saved', updated)
      toast.success(settings.t('card.saved'))
    } else {
      const created = await cards.saveCard(currentSummary.value, {
        name: cardName.value,
        engagement: engagement.value,
        notes: notes.value,
        rawOutput: combinedRawOutput.value || undefined,
      })
      savedRecord.value = created
      emit('saved', created)
      toast.success(settings.t('card.saved'))
    }
  } catch (err) {
    toast.error(settings.t('toast.error'), errorMessage(err))
  } finally {
    saving.value = false
  }
}

async function startEmulate() {
  if (!currentSummary.value || !canEmulate.value || !ensureConnected()) return
  const allowed = await authGuard.requestAuthorization(settings.t('card.emulate'))
  if (!allowed) return
  const target = { ...currentSummary.value }
  emit('emulate', target)
  emit('close')
  void rfSession.startEmulate(target).catch((err) => {
    toast.error(settings.t('toast.error'), errorMessage(err))
  })
}

function triggerClone() {
  if (!currentSummary.value) return
  emit('clone', { ...currentSummary.value })
}

function resolveWorkspacePath(filePath: string): string {
  if (/^(?:[A-Za-z]:[\\/]|\/)/.test(filePath)) return filePath
  const root = platform.paths.pm3Dir
  if (!root) return filePath
  const separator = root.includes('\\') ? '\\' : '/'
  return `${root.replace(/[\\/]+$/, '')}${separator}${filePath.split('/').join(separator)}`
}

async function shareDump() {
  const file = currentSummary.value?.dumpFile
  if (!file) return
  try {
    const name = basename(file)
    const mime = name.toLowerCase().endsWith('.json') ? 'application/json' : 'application/octet-stream'
    await shareFile(resolveWorkspacePath(file), mime, name)
    toast.success(settings.t('toast.shareOpened'))
  } catch (err) {
    toast.error(settings.t('toast.error'), errorMessage(err))
  }
}

async function confirmDeleteCard() {
  if (!props.savedCard || deleting.value) return
  deleting.value = true
  try {
    const id = props.savedCard.id
    await cards.deleteCard(id)
    deleteConfirmOpen.value = false
    toast.success(settings.t('toast.deleted'))
    emit('deleted', id)
    emit('close')
  } catch (err) {
    toast.error(settings.t('toast.error'), errorMessage(err))
  } finally {
    deleting.value = false
  }
}
</script>

<template>
  <Modal
    :open="open && Boolean(currentSummary)"
    :title="currentSummary?.protocolLabel || ''"
    :subtitle="currentSummary?.chipType || currentSummary?.manufacturer || undefined"
    wide
    @close="emit('close')"
  >
    <div v-if="currentSummary" class="result-sheet">
      <div class="result-sheet__badges">
        <span class="badge badge--accent">{{ currentSummary.band.toUpperCase() }}</span>
        <span class="badge badge--neutral">{{ currentSummary.protocolLabel }}</span>
        <span v-if="currentSummary.sizeLabel" class="badge badge--neutral">
          {{ currentSummary.sizeLabel }}
        </span>
        <span
          v-if="currentSummary.prng"
          class="badge"
          :class="prngBadgeClass(currentSummary.prng)"
        >
          {{ settings.t('card.prng') }}: {{ prngLabel(currentSummary.prng) }}
        </span>
        <span v-if="currentSummary.magicType" class="badge badge--accent">
          {{ settings.t('card.magic') }}: {{ currentSummary.magicType }}
        </span>
      </div>

      <div v-if="identifierRows.length" class="result-sheet__fields">
        <div v-for="row in identifierRows" :key="row.label" class="id-row">
          <div class="id-row__meta">
            <span class="id-row__label">{{ row.label }}</span>
            <span class="id-row__value" :class="{ mono: row.mono }">{{ row.value }}</span>
          </div>
          <button
            v-if="row.copyable"
            type="button"
            class="icon-btn icon-btn--bordered id-row__copy"
            :aria-label="`${settings.t('common.copy')} ${row.label}`"
            @click="copyField(row.value)"
          >
            <Copy :size="14" />
          </button>
        </div>
      </div>

      <div
        v-if="currentSummary.keysTotal !== undefined || currentSummary.dumpFile"
        class="result-sheet__status"
      >
        <span
          v-if="currentSummary.keysTotal !== undefined"
          class="badge badge--neutral mono"
        >
          {{
            settings.t('card.keysProgress', {
              found: currentSummary.keysFound ?? 0,
              total: currentSummary.keysTotal,
            })
          }}
        </span>
        <span v-if="currentSummary.dumpFile" class="badge badge--success">
          {{ settings.t('card.dumpReady') }} · {{ basename(currentSummary.dumpFile) }}
        </span>
      </div>

      <div v-if="needsMfcResources" class="resources-callout">
        <div class="resources-callout__body">
          <AlertTriangle :size="18" class="resources-callout__icon" />
          <div>
            <div class="resources-callout__title">{{ settings.t('card.resourcesNeeded') }}</div>
            <p class="resources-callout__desc">{{ settings.t('card.resourcesNeededBody') }}</p>
          </div>
        </div>

        <div v-if="resources.downloading" class="resources-callout__progress">
          <div class="progress-track">
            <div
              class="progress-fill"
              :style="{ width: `${resources.progressPercent}%` }"
            />
          </div>
          <span class="mono muted">{{ resources.progressPercent }}%</span>
        </div>

        <button
          type="button"
          class="btn btn--primary btn--block resources-callout__btn"
          :disabled="resources.downloading || resources.checking"
          @click="downloadResourcesNow"
        >
          <span v-if="resources.downloading || resources.checking" class="spinner spinner--sm" />
          <Download v-else :size="15" />
          {{
            resources.downloading
              ? settings.t('settings.downloading')
              : settings.t('card.downloadResourcesNow')
          }}
        </button>
      </div>

      <div
        v-if="(isMfc && !currentSummary.dumpFile) || (isCalypso && !currentSummary.dumpFile) || (isSimpleDumpProtocol && !currentSummary.dumpFile)"
        class="result-sheet__primary-cta"
      >
        <button
          v-if="isMfc && !currentSummary.dumpFile"
          type="button"
          class="btn btn--primary btn--lg btn--block cta-btn"
          @click="recoverKeys"
        >
          <KeyRound :size="16" />
          {{ settings.t('card.recoverKeys') }}
        </button>

        <button
          v-else-if="isCalypso && !currentSummary.dumpFile"
          type="button"
          class="btn btn--primary btn--lg btn--block cta-btn"
          :disabled="dumping"
          @click="runCalypsoDump"
        >
          <span v-if="dumping" class="spinner spinner--sm" />
          <Download v-else :size="16" />
          {{ settings.t('card.calypsoDump') }}
        </button>

        <button
          v-else-if="isSimpleDumpProtocol && !currentSummary.dumpFile"
          type="button"
          class="btn btn--primary btn--lg btn--block cta-btn"
          :disabled="dumping"
          @click="runFullDump"
        >
          <span v-if="dumping" class="spinner spinner--sm" />
          <Download v-else :size="16" />
          {{ settings.t('card.fullDump') }}
        </button>
      </div>

      <div class="action-grid">
        <button
          type="button"
          class="btn btn--outline action-grid__btn"
          :disabled="!canEmulate"
          @click="startEmulate"
        >
          <Radio :size="15" />
          {{ settings.t('card.emulate') }}
        </button>

        <button
          type="button"
          class="btn btn--outline action-grid__btn"
          @click="triggerClone"
        >
          <CopyPlus :size="15" />
          {{ settings.t('card.clone') }}
        </button>

        <button
          v-if="currentSummary.dumpFile"
          type="button"
          class="btn btn--outline action-grid__btn"
          @click="inspectorOpen = true"
        >
          <FileSearch :size="15" />
          {{ settings.t('card.inspectDump') }}
        </button>

        <button
          v-if="platform.info.capabilities.share && currentSummary.dumpFile"
          type="button"
          class="btn btn--outline action-grid__btn"
          @click="shareDump"
        >
          <Share2 :size="15" />
          {{ settings.t('files.share') }}
        </button>

        <button
          type="button"
          class="btn btn--outline action-grid__btn"
          @click="rawDrawerOpen = true"
        >
          <ScrollText :size="15" />
          {{ settings.t('card.rawLog') }}
        </button>
      </div>

      <section class="save-form">
        <div class="save-form__grid">
          <label class="field">
            <span class="field-label">{{ settings.t('card.cardName') }}</span>
            <input
              v-model="cardName"
              type="text"
              class="input"
              :placeholder="defaultCardName(currentSummary)"
            />
          </label>

          <label class="field">
            <span class="field-label">{{ settings.t('card.engagementTag') }}</span>
            <input
              v-model="engagement"
              type="text"
              class="input"
              :placeholder="settings.t('card.engagementPlaceholder')"
            />
          </label>
        </div>

        <label class="field">
          <span class="field-label">{{ settings.t('card.notes') }}</span>
          <textarea
            v-model="notes"
            class="textarea save-form__notes"
            rows="2"
            :placeholder="settings.t('card.notesPlaceholder')"
          />
        </label>

        <div class="save-form__actions">
          <button
            type="button"
            class="btn btn--primary save-form__submit"
            :disabled="saving"
            @click="saveOrUpdateCard"
          >
            <span v-if="saving" class="spinner spinner--sm" />
            <Save v-else :size="15" />
            {{
              activeSavedCard
                ? settings.t('card.updateCard')
                : settings.t('card.saveToCards')
            }}
          </button>

          <button
            v-if="savedCard"
            type="button"
            class="btn btn--danger save-form__delete"
            @click="deleteConfirmOpen = true"
          >
            <Trash2 :size="15" />
            {{ settings.t('card.deleteCard') }}
          </button>
        </div>
      </section>
    </div>

    <DumpInspectorModal
      v-if="currentSummary?.dumpFile"
      :open="inspectorOpen"
      :file-path="currentSummary.dumpFile"
      :file-name="basename(currentSummary.dumpFile)"
      @close="inspectorOpen = false"
    />

    <RawOutputDrawer
      :open="rawDrawerOpen"
      :command="combinedCommand || undefined"
      :output="combinedRawOutput"
      @close="rawDrawerOpen = false"
    />

    <Modal
      v-if="savedCard"
      :open="deleteConfirmOpen"
      :title="settings.t('card.deleteCard')"
      @close="deleteConfirmOpen = false"
    >
      <p class="delete-confirm__body">
        {{ settings.t('card.deleteCardConfirm', { name: savedCard.name }) }}
      </p>
      <template #foot>
        <button
          type="button"
          class="btn btn--outline"
          @click="deleteConfirmOpen = false"
        >
          {{ settings.t('common.cancel') }}
        </button>
        <button
          type="button"
          class="btn btn--danger"
          :disabled="deleting"
          @click="confirmDeleteCard"
        >
          <span v-if="deleting" class="spinner spinner--sm" />
          {{ settings.t('common.delete') }}
        </button>
      </template>
    </Modal>
  </Modal>
</template>

<style scoped>
.result-sheet {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.result-sheet__badges {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.result-sheet__fields {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel-inset);
  overflow: hidden;
}

.id-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 9px 12px;
  border-bottom: 1px solid var(--border);
}

.id-row:last-child {
  border-bottom: 0;
}

.id-row__meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.id-row__label {
  font-size: 11px;
  color: var(--muted);
}

.id-row__value {
  color: var(--text);
  font-size: 13px;
  font-weight: 500;
  word-break: break-word;
}

.id-row__copy {
  flex: none;
  min-width: 44px;
  min-height: 44px;
}

.result-sheet__status {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.resources-callout {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-md);
  background: var(--warning-dim);
}

.resources-callout__body {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}

.resources-callout__icon {
  color: var(--warning);
  flex: none;
  margin-top: 2px;
}

.resources-callout__title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text);
}

.resources-callout__desc {
  margin-top: 2px;
  font-size: 12.5px;
  color: var(--text-soft);
  line-height: 1.45;
}

.resources-callout__progress {
  display: flex;
  align-items: center;
  gap: 10px;
}

.progress-track {
  flex: 1;
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--panel-inset);
  overflow: hidden;
}

.progress-fill {
  height: 100%;
  background: var(--accent-solid);
  transition: width 180ms var(--ease-out);
}

.resources-callout__btn,
.cta-btn {
  min-height: 44px;
}

.action-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(125px, 1fr));
  gap: 8px;
}

.action-grid__btn {
  min-height: 44px;
}

.save-form {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding-top: 12px;
  border-top: 1px solid var(--border);
}

.save-form__grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}

.save-form__notes {
  min-height: 64px;
}

.save-form__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding-top: 2px;
}

.save-form__submit {
  flex: 1;
  min-height: 44px;
}

.save-form__delete {
  min-height: 44px;
}

.delete-confirm__body {
  font-size: 13px;
  color: var(--text-soft);
  line-height: 1.5;
}

@media (max-width: 640px) {
  .save-form__grid {
    grid-template-columns: 1fr;
  }

  .save-form__actions {
    flex-direction: column;
  }
}
</style>
