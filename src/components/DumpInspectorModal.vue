<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { AlertTriangle, Check, Copy, FileCode2, Layers } from 'lucide-vue-next'
import Modal from './Modal.vue'
import { readFile } from '@/services/backend'
import { parseJsonDump, type CardDumpDetail } from '@/parsers'
import { useSettingsStore } from '@/stores/settings'
import { useToastStore } from '@/stores/toast'
import { basename, copyText, errorMessage } from '@/utils/format'

const props = defineProps<{
  open: boolean
  filePath: string
  fileName?: string
}>()

const emit = defineEmits<{
  close: []
}>()

const settings = useSettingsStore()
const toast = useToastStore()

const loading = ref(false)
const loadError = ref('')
const parseWarning = ref('')
const rawContent = ref('')
const detail = ref<CardDumpDetail | null>(null)
const activeTab = ref<'structured' | 'raw'>('structured')
const copied = ref(false)

let loadSeq = 0

const displayName = computed(() => props.fileName || basename(props.filePath) || 'Dump')

const structuredTabLabel = computed(() => {
  if (detail.value?.sectors?.length) return settings.t('card.sectors')
  if (detail.value?.pages?.length) return settings.t('card.pages')
  return settings.t('card.rawBlocks')
})

const hasStructuredData = computed(() =>
  Boolean(
    detail.value?.sectors?.length ||
      detail.value?.pages?.length ||
      detail.value?.rawBlocks?.length,
  ),
)

const formattedJson = computed(() => {
  if (!rawContent.value) return ''
  try {
    return JSON.stringify(JSON.parse(rawContent.value), null, 2)
  } catch {
    return rawContent.value
  }
})

const modalSubtitle = computed(() => {
  const parts: string[] = []
  if (detail.value?.chipType) parts.push(detail.value.chipType)
  else if (detail.value?.fileType && detail.value.fileType !== 'unknown') parts.push(detail.value.fileType)
  if (detail.value?.uid) parts.push(`${settings.t('card.uid')} ${detail.value.uid}`)
  return parts.join(' · ') || props.filePath
})

function formatHexDisplay(hex: string): string {
  const clean = hex.replace(/\s+/g, '').toUpperCase()
  if (!clean) return '—'
  if (clean.length <= 16) return clean
  return clean.match(/.{1,4}/g)?.join(' ') ?? clean
}

function resetState() {
  loading.value = false
  loadError.value = ''
  parseWarning.value = ''
  rawContent.value = ''
  detail.value = null
  activeTab.value = 'structured'
  copied.value = false
}

async function loadDump() {
  if (!props.open || !props.filePath) {
    resetState()
    return
  }

  const seq = ++loadSeq
  loading.value = true
  loadError.value = ''
  parseWarning.value = ''
  rawContent.value = ''
  detail.value = null
  activeTab.value = 'structured'

  try {
    const res = await readFile(props.filePath, 'text', 'workspace')
    if (seq !== loadSeq) return
    rawContent.value = res.content

    if (!res.content.trim()) {
      parseWarning.value = settings.t('files.emptyFile')
      activeTab.value = 'raw'
      return
    }

    const parsed = parseJsonDump(res.content, props.fileName || props.filePath)
    if (seq !== loadSeq) return

    if (parsed.ok && parsed.data) {
      detail.value = parsed.data
      if (
        !parsed.data.sectors?.length &&
        !parsed.data.pages?.length &&
        !parsed.data.rawBlocks?.length
      ) {
        activeTab.value = 'raw'
      }
    } else {
      parseWarning.value = parsed.warnings[0] || settings.t('files.errorReading')
      activeTab.value = 'raw'
    }
  } catch (err) {
    if (seq !== loadSeq) return
    loadError.value = errorMessage(err)
  } finally {
    if (seq === loadSeq) {
      loading.value = false
    }
  }
}

watch([() => props.open, () => props.filePath], () => {
  void loadDump()
}, { immediate: true })

async function copyRawJson() {
  if (!formattedJson.value) return
  try {
    await copyText(formattedJson.value)
    copied.value = true
    toast.success(settings.t('toast.copied'))
    window.setTimeout(() => {
      copied.value = false
    }, 1600)
  } catch {
    toast.error(settings.t('toast.copyFailed'))
  }
}
</script>

<template>
  <Modal
    :open="open"
    :title="displayName"
    :subtitle="modalSubtitle"
    full
    flush
    @close="emit('close')"
  >
    <div class="inspector">
      <div class="inspector__bar">
        <div class="segmented inspector__tabs" role="tablist">
          <button
            role="tab"
            type="button"
            class="segmented__item"
            :class="{ 'segmented__item--active': activeTab === 'structured' }"
            :aria-selected="activeTab === 'structured'"
            @click="activeTab = 'structured'"
          >
            <Layers :size="14" />
            <span>{{ structuredTabLabel }}</span>
          </button>
          <button
            role="tab"
            type="button"
            class="segmented__item"
            :class="{ 'segmented__item--active': activeTab === 'raw' }"
            :aria-selected="activeTab === 'raw'"
            @click="activeTab = 'raw'"
          >
            <FileCode2 :size="14" />
            <span>{{ settings.t('card.rawJson') }}</span>
          </button>
        </div>

        <button
          v-if="rawContent"
          type="button"
          class="btn btn--outline btn--sm inspector__copy"
          @click="copyRawJson"
        >
          <Check v-if="copied" :size="14" />
          <Copy v-else :size="14" />
          <span>{{ copied ? settings.t('common.copied') : settings.t('common.copy') }}</span>
        </button>
      </div>

      <div v-if="loading" class="inspector__state">
        <span class="spinner" />
        <span class="muted">{{ settings.t('files.loadingFile') }}</span>
      </div>

      <div v-else-if="loadError" class="inspector__state">
        <div class="inspector__alert inspector__alert--error">
          <AlertTriangle :size="18" />
          <div>
            <div class="inspector__alert-title">{{ settings.t('files.errorReading') }}</div>
            <div class="inspector__alert-body">{{ loadError }}</div>
          </div>
        </div>
      </div>

      <div v-else class="inspector__content">
        <div v-if="parseWarning" class="inspector__alert inspector__alert--warn">
          <AlertTriangle :size="16" />
          <span>{{ parseWarning }}</span>
        </div>

        <template v-if="activeTab === 'structured'">
          <div v-if="detail" class="inspector__meta">
            <span v-if="detail.fileType && detail.fileType !== 'unknown'" class="badge badge--accent">
              {{ detail.fileType }}
            </span>
            <span v-if="detail.uid" class="badge badge--neutral mono">
              {{ settings.t('card.uid') }}: {{ detail.uid }}
            </span>
            <span v-if="detail.atqa" class="badge badge--neutral mono">
              {{ settings.t('card.atqa') }}: {{ detail.atqa }}
            </span>
            <span v-if="detail.sak" class="badge badge--neutral mono">
              {{ settings.t('card.sak') }}: {{ detail.sak }}
            </span>
          </div>

          <div v-if="detail?.sectors?.length" class="sectors">
            <article
              v-for="sector in detail.sectors"
              :key="sector.sector"
              class="sector-card"
            >
              <header class="sector-card__head">
                <span class="sector-card__num">Sector {{ sector.sector }}</span>
                <div class="sector-card__badges">
                  <span v-if="sector.keyA" class="badge badge--accent mono">
                    {{ settings.t('card.keyA') }} {{ sector.keyA }}
                  </span>
                  <span v-if="sector.keyB" class="badge badge--success mono">
                    {{ settings.t('card.keyB') }} {{ sector.keyB }}
                  </span>
                  <span v-if="sector.accessBits" class="badge badge--neutral mono">
                    {{ settings.t('card.access') }} {{ sector.accessBits }}
                  </span>
                </div>
              </header>

              <div v-if="sector.blocks.length" class="sector-card__blocks">
                <div
                  v-for="(block, idx) in sector.blocks"
                  :key="block.index"
                  class="block-row"
                  :class="{ 'block-row--trailer': idx === sector.blocks.length - 1 }"
                >
                  <span class="block-row__idx mono">
                    {{ String(block.index).padStart(3, '0') }}
                  </span>
                  <span class="block-row__hex mono">{{ formatHexDisplay(block.hex) }}</span>
                </div>
              </div>
              <div v-else class="sector-card__empty muted">
                {{ settings.t('common.notAvailable') }}
              </div>
            </article>
          </div>

          <div v-else-if="detail?.pages?.length" class="block-list">
            <div v-for="page in detail.pages" :key="page.page" class="block-row">
              <span class="block-row__idx mono">P{{ String(page.page).padStart(2, '0') }}</span>
              <span class="block-row__hex mono">{{ formatHexDisplay(page.hex) }}</span>
            </div>
          </div>

          <div v-else-if="detail?.rawBlocks?.length" class="block-list">
            <div v-for="blk in detail.rawBlocks" :key="blk.index" class="block-row">
              <span class="block-row__idx mono">B{{ String(blk.index).padStart(2, '0') }}</span>
              <span class="block-row__hex mono">{{ formatHexDisplay(blk.hex) }}</span>
            </div>
          </div>

          <div v-else-if="!hasStructuredData" class="empty-state">
            <div class="empty-icon">
              <Layers :size="20" />
            </div>
            <p class="empty-title">{{ settings.t('common.notAvailable') }}</p>
            <p class="empty-body">{{ parseWarning || settings.t('files.emptyFile') }}</p>
            <button
              v-if="rawContent"
              type="button"
              class="btn btn--outline empty-action"
              @click="activeTab = 'raw'"
            >
              <FileCode2 :size="15" />
              {{ settings.t('card.rawJson') }}
            </button>
          </div>
        </template>

        <template v-else>
          <pre v-if="formattedJson" class="inspector__pre mono">{{ formattedJson }}</pre>
          <div v-else class="empty-state">
            <p class="empty-title">{{ settings.t('files.emptyFile') }}</p>
          </div>
        </template>
      </div>
    </div>

    <template #foot>
      <button v-if="rawContent" type="button" class="btn btn--outline" @click="copyRawJson">
        <Check v-if="copied" :size="15" />
        <Copy v-else :size="15" />
        {{ copied ? settings.t('common.copied') : settings.t('common.copy') }}
      </button>
      <button type="button" class="btn btn--primary" @click="emit('close')">
        {{ settings.t('common.close') }}
      </button>
    </template>
  </Modal>
</template>

<style scoped>
.inspector {
  display: flex;
  flex-direction: column;
  min-height: 100%;
}

.inspector__bar {
  position: sticky;
  top: 0;
  z-index: 2;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--border);
  background: var(--panel-solid);
}

.inspector__tabs {
  min-width: 0;
}

.inspector__copy {
  flex: none;
}

.inspector__state {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 40px 18px;
}

.inspector__content {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 14px 16px 20px;
}

.inspector__alert {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 10px 12px;
  border-radius: var(--radius-md);
  border: 1px solid var(--border);
  font-size: 12.5px;
  line-height: 1.45;
}

.inspector__alert--warn {
  background: var(--warning-dim);
  color: var(--text);
  border-color: rgba(211, 160, 79, 0.35);
}

.inspector__alert--warn svg {
  color: var(--warning);
  flex: none;
  margin-top: 2px;
}

.inspector__alert--error {
  background: var(--danger-dim);
  color: var(--text);
  border-color: rgba(224, 108, 117, 0.35);
}

.inspector__alert--error svg {
  color: var(--danger);
  flex: none;
  margin-top: 2px;
}

.inspector__alert-title {
  font-weight: 600;
}

.inspector__alert-body {
  color: var(--muted);
  margin-top: 2px;
  word-break: break-word;
}

.inspector__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.sectors {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.sector-card {
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel);
  overflow: hidden;
}

.sector-card__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 12px;
  border-bottom: 1px solid var(--border);
  background: var(--panel-inset);
}

.sector-card__num {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text);
}

.sector-card__badges {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.sector-card__blocks,
.block-list {
  display: flex;
  flex-direction: column;
}

.block-list {
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel);
  overflow: hidden;
}

.block-row {
  display: flex;
  align-items: baseline;
  gap: 10px;
  padding: 7px 12px;
  border-bottom: 1px solid var(--border);
}

.block-row:last-child {
  border-bottom: 0;
}

.block-row--trailer {
  background: var(--accent-faint);
}

.block-row__idx {
  flex: none;
  min-width: 32px;
  color: var(--muted);
  font-size: 11.5px;
}

.block-row__hex {
  min-width: 0;
  flex: 1;
  color: var(--text-soft);
  font-size: 12px;
  line-height: 1.5;
  word-break: break-word;
}

.sector-card__empty {
  padding: 10px 12px;
  font-size: 12px;
}

.inspector__pre {
  margin: 0;
  padding: 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--bg-deep);
  color: var(--text-soft);
  font-size: 12px;
  line-height: 1.55;
  white-space: pre-wrap;
  word-break: break-word;
  overflow: auto;
}

@media (max-width: 640px) {
  .inspector__bar {
    flex-wrap: wrap;
    padding: 10px 14px;
  }

  .inspector__tabs {
    flex: 1;
  }

  .inspector__tabs .segmented__item {
    min-height: 44px;
  }

  .inspector__copy {
    min-height: 44px;
  }

  .inspector__content {
    padding: 12px 14px 18px;
  }

  .block-row {
    flex-direction: column;
    gap: 2px;
    padding: 8px 10px;
  }
}
</style>
