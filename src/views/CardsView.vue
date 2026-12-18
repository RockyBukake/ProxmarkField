<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  CreditCard,
  Download,
  FileUp,
  FolderOpen,
  KeyRound,
  Loader2,
  Radio,
  Search,
  Trash2,
  X,
} from 'lucide-vue-next'
import CardResultSheet from '@/components/CardResultSheet.vue'
import CloneWizardSheet from '@/components/CloneWizardSheet.vue'
import Modal from '@/components/Modal.vue'
import type { CardSummary } from '@/parsers'
import { importFiles, isTauri, type ImportFilePayload } from '@/services/backend'
import { useAuthGuard } from '@/composables/useAuthGuard'
import { useCardsStore, type SavedCard } from '@/stores/cards'
import { useConnectionStore } from '@/stores/connection'
import { buildEmulateCommands, useRfSessionStore } from '@/stores/rfSession'
import { useSettingsStore } from '@/stores/settings'
import { useToastStore } from '@/stores/toast'
import { errorMessage, formatDate } from '@/utils/format'

const router = useRouter()
const cards = useCardsStore()
const connection = useConnectionStore()
const rfSession = useRfSessionStore()
const settings = useSettingsStore()
const toast = useToastStore()
const authGuard = useAuthGuard()

const searchQuery = ref('')
const bandFilter = ref<'all' | 'hf' | 'lf'>('all')
const selectedEngagement = ref('')

const importInput = ref<HTMLInputElement | null>(null)
const importBusy = ref(false)
const exportBusy = ref(false)
const wipeConfirmOpen = ref(false)

const resultSheetOpen = ref(false)
const activeCardId = ref<string | null>(null)
const activeCard = computed<SavedCard | null>(
  () => cards.cards.find((card) => card.id === activeCardId.value) ?? null,
)

const cloneOpen = ref(false)
const cloneSource = ref<CardSummary | null>(null)

onMounted(() => {
  void cards.init()
})

watch(
  () => cards.engagements,
  (tags) => {
    if (selectedEngagement.value && !tags.includes(selectedEngagement.value)) {
      selectedEngagement.value = ''
    }
  },
)

const filteredCards = computed(() => {
  const q = searchQuery.value.trim().toLowerCase()
  const tag = selectedEngagement.value.trim().toLowerCase()

  return cards.cards.filter((card) => {
    if (bandFilter.value !== 'all' && card.summary.band !== bandFilter.value) {
      return false
    }
    if (tag && card.engagement.trim().toLowerCase() !== tag) {
      return false
    }
    if (!q) return true

    const haystack = [
      card.name,
      card.engagement,
      card.notes,
      card.summary.uid,
      card.summary.protocol,
      card.summary.protocolLabel,
      card.summary.chipType ?? '',
      card.summary.fc ?? '',
      card.summary.cn ?? '',
    ]
      .join(' ')
      .toLowerCase()
    return haystack.includes(q)
  })
})

function cardIdentifier(summary: CardSummary): string {
  if (summary.fc && summary.cn) return `FC ${summary.fc} · CN ${summary.cn}`
  return summary.uid || summary.rawHex || '—'
}

function keyCoverageLabel(summary: CardSummary): string {
  if (summary.keysFound !== undefined && summary.keysTotal) {
    return settings.t('card.keysProgress', {
      found: summary.keysFound,
      total: summary.keysTotal,
    })
  }
  return ''
}

function formatCardDate(ms: number): string {
  if (!Number.isFinite(ms) || ms <= 0) return '—'
  const diffSec = Math.max(0, Math.floor((Date.now() - ms) / 1000))
  if (diffSec < 60) return 'Just now'
  if (diffSec < 3600) return `${Math.floor(diffSec / 60)}m ago`
  if (diffSec < 86400) return `${Math.floor(diffSec / 3600)}h ago`
  if (diffSec < 7 * 86400) return `${Math.floor(diffSec / 86400)}d ago`
  return formatDate(Math.floor(ms / 1000), settings.resolvedLocale)
}

function canEmulate(summary: CardSummary): boolean {
  return buildEmulateCommands(summary) !== null
}

function toggleEngagement(tag: string) {
  selectedEngagement.value = selectedEngagement.value === tag ? '' : tag
}

function clearFilters() {
  searchQuery.value = ''
  bandFilter.value = 'all'
  selectedEngagement.value = ''
}

function openCard(card: SavedCard) {
  activeCardId.value = card.id
  resultSheetOpen.value = true
}

function onCardSaved(saved?: SavedCard) {
  if (saved?.id) {
    activeCardId.value = saved.id
  }
}

function onCardDeleted() {
  resultSheetOpen.value = false
  activeCardId.value = null
}

function onOpenClone(summary?: CardSummary) {
  const target = summary ?? activeCard.value?.summary ?? null
  if (!target) return
  resultSheetOpen.value = false
  cloneSource.value = target
  cloneOpen.value = true
}

async function runEmulate(summary: CardSummary | null, label?: string) {
  if (!summary) return
  if (!connection.isConnected) {
    toast.warning(settings.t('scan.connectFirst'))
    return
  }
  if (rfSession.isRunning) {
    rfSession.sheetOpen = true
    return
  }

  const targetLabel = label || summary.uid || summary.protocolLabel
  const allowed = await authGuard.requestAuthorization(targetLabel)
  if (!allowed) return

  try {
    await rfSession.startEmulate(summary)
  } catch (err) {
    toast.error(settings.t('common.error'), errorMessage(err))
  }
}

function triggerImport() {
  if (!isTauri) {
    toast.info(settings.t('error.noTauri'))
    return
  }
  importInput.value?.click()
}

function fileToBase64(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onerror = () => reject(reader.error ?? new Error('Could not read the selected file.'))
    reader.onload = () => {
      const result = String(reader.result ?? '')
      resolve(result.includes(',') ? result.slice(result.indexOf(',') + 1) : result)
    }
    reader.readAsDataURL(file)
  })
}

async function onImportChange(event: Event) {
  const input = event.target as HTMLInputElement
  const selected = [...(input.files ?? [])]
  input.value = ''
  if (!selected.length || importBusy.value) return

  importBusy.value = true
  try {
    const payloads: ImportFilePayload[] = []
    for (const file of selected) {
      payloads.push({ name: file.name, data: await fileToBase64(file) })
    }
    const result = await importFiles('workspace', '', payloads, true)
    await cards.discoverWorkspaceDumps()
    toast.success(settings.t('files.importSuccess', { count: result.imported }))
  } catch (err) {
    toast.error(settings.t('files.importFailed'), errorMessage(err))
  } finally {
    importBusy.value = false
  }
}

async function runExport(wipeAfter: boolean) {
  if (exportBusy.value) return
  exportBusy.value = true
  try {
    await cards.exportEngagement(selectedEngagement.value, wipeAfter)
    if (wipeAfter) {
      wipeConfirmOpen.value = false
      if (selectedEngagement.value && !cards.engagements.includes(selectedEngagement.value)) {
        selectedEngagement.value = ''
      }
    }
  } catch (err) {
    toast.error(settings.t('files.exportFailed'), errorMessage(err))
  } finally {
    exportBusy.value = false
  }
}
</script>

<template>
  <div class="page cards-page">
    <header class="page-head">
      <div>
        <div class="cards-title-row">
          <h1 class="page-title">{{ settings.t('cards.title') }}</h1>
          <span v-if="cards.cards.length > 0" class="badge badge--neutral">
            {{ settings.t('cards.countLabel', { count: cards.cards.length }) }}
          </span>
        </div>
        <p class="page-subtitle">{{ settings.t('cards.subtitle') }}</p>
      </div>

      <div class="head-actions">
        <input
          ref="importInput"
          class="hidden-file-input"
          type="file"
          accept=".json,.bin,.eml"
          multiple
          @change="onImportChange"
        />
        <button class="btn btn--outline" @click="router.push('/files')">
          <FolderOpen :size="15" />
          {{ settings.t('cards.rawFiles') }}
        </button>
        <button class="btn btn--primary" :disabled="importBusy" @click="triggerImport">
          <Loader2 v-if="importBusy" :size="15" class="spinning" />
          <FileUp v-else :size="15" />
          {{ settings.t('cards.importDump') }}
        </button>
      </div>
    </header>

    <!-- Search & filters -->
    <section v-if="cards.cards.length > 0" class="cards-controls">
      <label class="input-with-icon cards-search">
        <Search :size="15" />
        <input
          v-model="searchQuery"
          type="search"
          class="input"
          :placeholder="settings.t('cards.searchPlaceholder')"
        />
        <button
          v-if="searchQuery"
          type="button"
          class="cards-search__clear"
          aria-label="Clear search"
          @click="searchQuery = ''"
        >
          <X :size="14" />
        </button>
      </label>

      <div class="cards-pills">
        <button
          type="button"
          class="pill"
          :class="{ 'pill--active': bandFilter === 'all' }"
          @click="bandFilter = 'all'"
        >
          {{ settings.t('cards.filterAll') }}
        </button>
        <button
          type="button"
          class="pill"
          :class="{ 'pill--active': bandFilter === 'hf' }"
          @click="bandFilter = 'hf'"
        >
          {{ settings.t('cards.filterHf') }}
        </button>
        <button
          type="button"
          class="pill"
          :class="{ 'pill--active': bandFilter === 'lf' }"
          @click="bandFilter = 'lf'"
        >
          {{ settings.t('cards.filterLf') }}
        </button>

        <button
          v-for="tag in cards.engagements"
          :key="tag"
          type="button"
          class="pill pill--tag"
          :class="{ 'pill--active': selectedEngagement === tag }"
          @click="toggleEngagement(tag)"
        >
          #{{ tag }}
        </button>
      </div>

      <!-- Engagement export/wipe bar -->
      <div class="cards-engagement-bar panel">
        <span class="cards-engagement-bar__scope">
          {{ selectedEngagement ? `#${selectedEngagement}` : settings.t('cards.filterAll') }}
          <span class="muted"> · {{ filteredCards.length }}</span>
        </span>
        <div class="cards-engagement-bar__actions">
          <button
            class="btn btn--outline"
            :disabled="exportBusy"
            @click="runExport(false)"
          >
            <Loader2 v-if="exportBusy" :size="14" class="spinning" />
            <Download v-else :size="14" />
            {{ settings.t('cards.exportEngagement') }}
          </button>
          <button
            class="btn btn--danger"
            :disabled="exportBusy"
            @click="wipeConfirmOpen = true"
          >
            <Trash2 :size="14" />
            {{ settings.t('cards.exportAndWipe') }}
          </button>
        </div>
      </div>
    </section>

    <!-- Loading skeletons -->
    <div v-if="cards.loading && cards.cards.length === 0" class="cards-list">
      <div v-for="idx in 4" :key="idx" class="skeleton card-skeleton" />
    </div>

    <!-- Empty library state -->
    <div v-else-if="cards.cards.length === 0" class="panel empty-state">
      <span class="empty-icon"><CreditCard :size="22" /></span>
      <h2 class="empty-title">{{ settings.t('cards.emptyTitle') }}</h2>
      <p class="empty-body">{{ settings.t('cards.emptyBody') }}</p>
      <button class="btn btn--primary empty-action" @click="router.push('/')">
        <Radio :size="15" />
        {{ settings.t('cards.scanNow') }}
      </button>
    </div>

    <!-- Filtered empty state -->
    <div v-else-if="filteredCards.length === 0" class="panel empty-state">
      <span class="empty-icon"><Search :size="20" /></span>
      <h2 class="empty-title">{{ settings.t('error.notFound') }}</h2>
      <button class="btn btn--outline empty-action" @click="clearFilters">
        {{ settings.t('cards.filterAll') }}
      </button>
    </div>

    <!-- Card list -->
    <div v-else class="cards-list">
      <article
        v-for="card in filteredCards"
        :key="card.id"
        class="panel card-row"
        tabindex="0"
        role="button"
        @click="openCard(card)"
        @keydown.enter.prevent="openCard(card)"
        @keydown.space.prevent="openCard(card)"
      >
        <div class="card-row__main">
          <div class="card-row__top">
            <span class="badge badge--accent">{{ card.summary.protocolLabel }}</span>
            <span class="badge">{{ card.summary.band.toUpperCase() }}</span>
            <span v-if="card.engagement" class="badge badge--neutral">#{{ card.engagement }}</span>
          </div>

          <h3 class="card-row__name truncate">{{ card.name }}</h3>

          <div class="card-row__meta">
            <code class="card-row__uid mono">{{ cardIdentifier(card.summary) }}</code>
            <span v-if="keyCoverageLabel(card.summary)" class="badge badge--neutral">
              <KeyRound :size="11" />
              {{ keyCoverageLabel(card.summary) }}
            </span>
            <span v-if="card.summary.dumpFile" class="badge badge--success">
              {{ settings.t('card.dumpReady') }}
            </span>
            <span class="card-row__date muted">{{ formatCardDate(card.updatedAt) }}</span>
          </div>
        </div>

        <button
          type="button"
          class="btn btn--outline card-row__sim"
          :disabled="!canEmulate(card.summary)"
          :title="settings.t('cards.simQuick')"
          @click.stop="runEmulate(card.summary, card.name)"
        >
          <Radio :size="15" />
          <span>Sim</span>
        </button>
      </article>
    </div>

    <!-- Wipe confirmation modal -->
    <Modal
      :open="wipeConfirmOpen"
      :title="settings.t('cards.wipeConfirmTitle')"
      @close="wipeConfirmOpen = false"
    >
      <p class="wipe-body">{{ settings.t('cards.wipeConfirmBody') }}</p>
      <template #foot>
        <button class="btn btn--outline" :disabled="exportBusy" @click="wipeConfirmOpen = false">
          {{ settings.t('common.cancel') }}
        </button>
        <button class="btn btn--danger" :disabled="exportBusy" @click="runExport(true)">
          <Loader2 v-if="exportBusy" :size="14" class="spinning" />
          {{ settings.t('cards.wipeConfirmAction') }}
        </button>
      </template>
    </Modal>

    <CardResultSheet
      :open="resultSheetOpen"
      :summary="activeCard?.summary ?? null"
      :saved-card="activeCard"
      :raw-output="activeCard?.rawOutput"
      @close="resultSheetOpen = false"
      @saved="onCardSaved"
      @deleted="onCardDeleted"
      @clone="onOpenClone"
      @emulate="resultSheetOpen = false"
    />

    <CloneWizardSheet
      :open="cloneOpen"
      :source="cloneSource"
      @close="cloneOpen = false"
    />
  </div>
</template>

<style scoped>
.cards-title-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.hidden-file-input {
  display: none;
}

.head-actions .btn {
  min-height: var(--touch-min);
}

.cards-controls {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin-bottom: 16px;
}

.cards-search {
  display: block;
}

.cards-search .input {
  min-height: var(--touch-min);
  padding-right: 36px;
}

.cards-search__clear {
  position: absolute;
  right: 4px;
  top: 50%;
  transform: translateY(-50%);
  display: grid;
  place-items: center;
  min-width: 36px;
  min-height: 36px;
  border-radius: var(--radius-sm);
  color: var(--muted);
}

@media (max-width: 860px) {
  .cards-search__clear {
    min-width: 44px;
    min-height: 44px;
  }
}

.cards-search__clear:hover {
  color: var(--text);
  background: var(--panel-hover);
}

.cards-pills {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.pill {
  display: inline-flex;
  align-items: center;
  min-height: 36px;
  padding: 0 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-pill);
  background: var(--panel);
  color: var(--muted);
  font-size: 12.5px;
  font-weight: 500;
  transition:
    background var(--transition),
    border-color var(--transition),
    color var(--transition);
}

.pill:hover {
  color: var(--text);
  border-color: var(--border-strong);
}

.pill--active {
  background: var(--accent-dim);
  border-color: var(--border-accent);
  color: var(--accent);
}

.cards-engagement-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 14px;
  flex-wrap: wrap;
}

.cards-engagement-bar__scope {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-soft);
}

.cards-engagement-bar__actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.cards-engagement-bar__actions .btn {
  min-height: var(--touch-min);
}

.cards-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.card-skeleton {
  height: 88px;
}

.card-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 14px 16px;
  cursor: pointer;
  transition:
    background var(--transition),
    border-color var(--transition);
}

.card-row:hover {
  background: var(--panel-strong);
  border-color: var(--border-strong);
}

.card-row__main {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  flex: 1;
}

.card-row__top {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.card-row__name {
  font-size: 14px;
  font-weight: 600;
  color: var(--text);
}

.card-row__meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.card-row__uid {
  font-size: 12px;
  color: var(--text-soft);
}

.card-row__date {
  font-size: 11.5px;
}

.card-row__sim {
  flex: none;
  min-height: 40px;
  min-width: 68px;
}

.wipe-body {
  font-size: 13px;
  line-height: 1.55;
  color: var(--text-soft);
}

.spinning {
  animation: spin 0.8s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

@media (max-width: 860px) {
  .pill {
    min-height: var(--touch-min);
    padding: 0 14px;
  }

  .card-row__sim {
    min-height: var(--touch-min);
  }
}
</style>
