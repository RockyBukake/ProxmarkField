<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  Activity,
  AlertCircle,
  ArrowRight,
  CheckCircle2,
  CreditCard,
  Radio,
  Search,
  Sparkles,
  Terminal,
  WifiOff,
  X,
} from 'lucide-vue-next'
import CardResultSheet from '@/components/CardResultSheet.vue'
import CloneWizardSheet from '@/components/CloneWizardSheet.vue'
import RawOutputDrawer from '@/components/RawOutputDrawer.vue'
import {
  parseHf14aInfo,
  parseHfSearch,
  parseHwTune,
  parseLfSearch,
  parseLfT55xxDetect,
  type BlankInfo,
  type CardSummary,
  type ParsedResult,
  type TuneInfo,
} from '@/parsers'
import { defaultCardName, type SavedCard, useCardsStore } from '@/stores/cards'
import { useConnectionStore } from '@/stores/connection'
import { useSettingsStore } from '@/stores/settings'
import { useToastStore } from '@/stores/toast'
import * as pm3Runner from '@/services/pm3Runner'
import { stripAnsi } from '@/utils/ansi'
import { errorMessage } from '@/utils/format'

type ScanMode = 'auto' | 'hf' | 'lf'

interface RecentCardItem {
  key: string
  title: string
  subtitle: string
  band: 'hf' | 'lf'
  summary: CardSummary
  savedCard: SavedCard | null
  rawOutput: string
  command: string
}

const router = useRouter()
const cards = useCardsStore()
const connection = useConnectionStore()
const settings = useSettingsStore()
const toast = useToastStore()

const scanMode = ref<ScanMode>('auto')
const scanning = ref(false)
const checkingBlank = ref(false)
const tuning = ref(false)
const scanStatus = ref('')

const scanFeedback = ref<{
  kind: 'no-tag' | 'unparsed'
  command: string
  raw: string
} | null>(null)

const blankResult = ref<{
  hf: BlankInfo | null
  lf: BlankInfo | null
  raw: string
} | null>(null)

const tuneResult = ref<{
  info: TuneInfo | null
  raw: string
} | null>(null)

const resultSheetOpen = ref(false)
const resultSummary = ref<CardSummary | null>(null)
const resultSavedCard = ref<SavedCard | null>(null)
const resultRawOutput = ref('')
const resultCommand = ref('')

const cloneSheetOpen = ref(false)
const cloneSource = ref<CardSummary | null>(null)

const rawDrawerOpen = ref(false)
const rawDrawerCommand = ref('')
const rawDrawerOutput = ref('')

const isBusy = computed(() => scanning.value || checkingBlank.value || tuning.value)

const recentItems = computed<RecentCardItem[]>(() => {
  if (cards.recentScans.length > 0) {
    return cards.recentScans.map((entry, idx) => {
      const matched = cards.findBySummary(entry.summary)
      return {
        key: `recent-${entry.summary.protocol}-${entry.summary.uid}-${idx}`,
        title: matched?.name || defaultCardName(entry.summary),
        subtitle: entry.summary.uid || entry.summary.protocolLabel,
        band: entry.summary.band,
        summary: entry.summary,
        savedCard: matched,
        rawOutput: entry.raw,
        command: entry.summary.band === 'lf' ? 'lf search' : 'hf search',
      }
    })
  }
  return cards.cards.slice(0, 3).map((card) => ({
    key: `saved-${card.id}`,
    title: card.name,
    subtitle: card.summary.uid || card.summary.protocolLabel,
    band: card.summary.band,
    summary: card.summary,
    savedCard: card,
    rawOutput: card.rawOutput ?? '',
    command: card.summary.band === 'lf' ? 'lf search' : 'hf search',
  }))
})

onMounted(() => {
  void cards.init()
})

function openRawLog(command: string, output: string) {
  rawDrawerCommand.value = command
  rawDrawerOutput.value = output
  rawDrawerOpen.value = true
}

function openInTerminal(command: string) {
  void router.push(
    command ? { name: 'terminal', query: { prefill: command } } : { name: 'terminal' },
  )
}

function openResult(
  summary: CardSummary,
  raw: string,
  command: string,
  savedCard: SavedCard | null = null,
) {
  resultSummary.value = summary
  resultSavedCard.value = savedCard ?? cards.findBySummary(summary)
  resultRawOutput.value = raw
  resultCommand.value = command
  resultSheetOpen.value = true
}

function handleCloneFromResult(summary: CardSummary) {
  resultSheetOpen.value = false
  cloneSource.value = summary
  cloneSheetOpen.value = true
}

function ensureConnectedOrPrompt(): boolean {
  if (connection.isConnected) return true
  connection.quickConnectOpen = true
  return false
}

async function maybeEnrichHfCard(
  summary: CardSummary,
  initialRaw: string,
): Promise<{ summary: CardSummary; raw: string; command: string }> {
  const needsInfo =
    (summary.protocol === 'mfc' || summary.protocol === 'iso14443a') &&
    (!summary.prng || !summary.magicType)
  if (!needsInfo) {
    return { summary, raw: initialRaw, command: 'hf search' }
  }
  try {
    const infoRes = await pm3Runner.runCommand('hf 14a info', 20000)
    const infoClean = stripAnsi(infoRes.output)
    const combinedRaw = `${initialRaw}\n\n> hf 14a info\n${infoClean}`
    const parsedInfo = parseHfSearch(infoClean, 'hf 14a info')
    if (parsedInfo.ok && parsedInfo.data) {
      const extra = parsedInfo.data
      const merged: CardSummary = {
        ...summary,
        uid: summary.uid || extra.uid,
        atqa: summary.atqa ?? extra.atqa,
        sak: summary.sak ?? extra.sak,
        manufacturer: summary.manufacturer ?? extra.manufacturer,
        chipType: summary.chipType ?? extra.chipType,
        sizeLabel: summary.sizeLabel ?? extra.sizeLabel,
        prng: summary.prng ?? extra.prng,
        magicType: summary.magicType ?? extra.magicType,
        ndefSummary: summary.ndefSummary ?? extra.ndefSummary,
      }
      return { summary: merged, raw: combinedRaw, command: 'hf search' }
    }
    return { summary, raw: combinedRaw, command: 'hf search' }
  } catch {
    return { summary, raw: initialRaw, command: 'hf search' }
  }
}

function isCleanNoTag(parsed: ParsedResult<CardSummary>): boolean {
  return !parsed.ok && parsed.confidence === 'high'
}

async function runScan() {
  if (isBusy.value) return
  if (!ensureConnectedOrPrompt()) return

  scanning.value = true
  scanStatus.value = settings.t('scan.holdTag')
  scanFeedback.value = null

  try {
    if (scanMode.value === 'hf') {
      const res = await pm3Runner.runCommand('hf search', 30000)
      const raw = stripAnsi(res.output)
      const parsed = parseHfSearch(raw, 'hf search')
      if (parsed.ok && parsed.data) {
        const enriched = await maybeEnrichHfCard(parsed.data, raw)
        cards.addRecentScan(enriched.summary, enriched.raw)
        openResult(enriched.summary, enriched.raw, enriched.command)
      } else {
        scanFeedback.value = {
          kind: isCleanNoTag(parsed) ? 'no-tag' : 'unparsed',
          command: 'hf search',
          raw,
        }
      }
      return
    }

    if (scanMode.value === 'lf') {
      const res = await pm3Runner.runCommand('lf search', 30000)
      const raw = stripAnsi(res.output)
      const parsed = parseLfSearch(raw, 'lf search')
      if (parsed.ok && parsed.data) {
        cards.addRecentScan(parsed.data, raw)
        openResult(parsed.data, raw, 'lf search')
      } else {
        scanFeedback.value = {
          kind: isCleanNoTag(parsed) ? 'no-tag' : 'unparsed',
          command: 'lf search',
          raw,
        }
      }
      return
    }

    // Auto mode: HF first, then LF on miss.
    const hfRes = await pm3Runner.runCommand('hf search', 30000)
    const hfRaw = stripAnsi(hfRes.output)
    const hfParsed = parseHfSearch(hfRaw, 'hf search')
    if (hfParsed.ok && hfParsed.data) {
      const enriched = await maybeEnrichHfCard(hfParsed.data, hfRaw)
      cards.addRecentScan(enriched.summary, enriched.raw)
      openResult(enriched.summary, enriched.raw, enriched.command)
      return
    }

    scanStatus.value = settings.t('scan.hfMissTryingLf')
    const lfRes = await pm3Runner.runCommand('lf search', 30000)
    const lfRaw = stripAnsi(lfRes.output)
    const lfParsed = parseLfSearch(lfRaw, 'lf search')
    const combinedRaw = `> hf search\n${hfRaw}\n\n> lf search\n${lfRaw}`

    if (lfParsed.ok && lfParsed.data) {
      cards.addRecentScan(lfParsed.data, combinedRaw)
      openResult(lfParsed.data, combinedRaw, 'lf search')
      return
    }

    const bothNoTag = isCleanNoTag(hfParsed) && isCleanNoTag(lfParsed)
    scanFeedback.value = {
      kind: bothNoTag ? 'no-tag' : 'unparsed',
      command: bothNoTag ? 'hf search' : isCleanNoTag(lfParsed) ? 'hf search' : 'lf search',
      raw: combinedRaw,
    }
  } catch (err) {
    toast.error(settings.t('toast.error'), errorMessage(err))
  } finally {
    scanning.value = false
    scanStatus.value = ''
  }
}

async function runCheckBlank() {
  if (isBusy.value) return
  if (!ensureConnectedOrPrompt()) return

  checkingBlank.value = true
  try {
    const hfRes = await pm3Runner.runCommand('hf 14a info', 20000)
    const hfRaw = stripAnsi(hfRes.output)
    const hfParsed = parseHf14aInfo(hfRaw)

    const lfRes = await pm3Runner.runCommand('lf t55xx detect', 20000)
    const lfRaw = stripAnsi(lfRes.output)
    const lfParsed = parseLfT55xxDetect(lfRaw)

    blankResult.value = {
      hf: hfParsed.ok ? hfParsed.data : null,
      lf: lfParsed.ok ? lfParsed.data : null,
      raw: `> hf 14a info\n${hfRaw}\n\n> lf t55xx detect\n${lfRaw}`,
    }
  } catch (err) {
    toast.error(settings.t('toast.error'), errorMessage(err))
  } finally {
    checkingBlank.value = false
  }
}

async function runQuickTune() {
  if (isBusy.value) return
  if (!ensureConnectedOrPrompt()) return

  tuning.value = true
  try {
    const res = await pm3Runner.runCommand('hw tune', 30000)
    const raw = stripAnsi(res.output)
    const parsed = parseHwTune(raw, 'hw tune')
    tuneResult.value = {
      info: parsed.ok ? parsed.data : null,
      raw,
    }
    if (!parsed.ok) {
      toast.warning(settings.t('scan.quickTune'), parsed.warnings[0] || settings.t('common.error'))
    }
  } catch (err) {
    toast.error(settings.t('toast.error'), errorMessage(err))
  } finally {
    tuning.value = false
  }
}

function formatVoltage(v: number | null): string {
  if (v === null) return '—'
  return `${v.toFixed(2)} V (${Math.round(v * 1000)} mV)`
}

function verdictBadgeClass(ok: boolean): string {
  return ok ? 'badge--success' : 'badge--warning'
}
</script>

<template>
  <div class="page scan-page">
    <header class="page-head">
      <div>
        <h1 class="page-title">{{ settings.t('scan.title') }}</h1>
        <p class="page-subtitle">{{ settings.t('scan.subtitle') }}</p>
      </div>
    </header>

    <section class="scan-controls">
      <div class="segmented scan-mode" role="radiogroup" :aria-label="settings.t('scan.title')">
        <button
          type="button"
          role="radio"
          class="segmented__item"
          :class="{ 'segmented__item--active': scanMode === 'auto' }"
          :aria-checked="scanMode === 'auto'"
          :disabled="isBusy"
          @click="scanMode = 'auto'"
        >
          {{ settings.t('scan.modeAuto') }}
        </button>
        <button
          type="button"
          role="radio"
          class="segmented__item"
          :class="{ 'segmented__item--active': scanMode === 'hf' }"
          :aria-checked="scanMode === 'hf'"
          :disabled="isBusy"
          @click="scanMode = 'hf'"
        >
          {{ settings.t('scan.modeHf') }}
        </button>
        <button
          type="button"
          role="radio"
          class="segmented__item"
          :class="{ 'segmented__item--active': scanMode === 'lf' }"
          :aria-checked="scanMode === 'lf'"
          :disabled="isBusy"
          @click="scanMode = 'lf'"
        >
          {{ settings.t('scan.modeLf') }}
        </button>
      </div>

      <button
        type="button"
        class="scan-hero"
        :class="{
          'scan-hero--scanning': scanning,
          'scan-hero--offline': !connection.isConnected,
        }"
        :disabled="checkingBlank || tuning"
        @click="runScan"
      >
        <span class="scan-hero__ring" aria-hidden="true" />
        <span class="scan-hero__icon">
          <WifiOff v-if="!connection.isConnected" :size="26" />
          <Radio v-else :size="28" />
        </span>
        <span class="scan-hero__copy">
          <span class="scan-hero__title">
            {{
              !connection.isConnected
                ? settings.t('connect.tapToConnect')
                : scanning
                  ? settings.t('scan.scanning')
                  : settings.t('scan.scanCard')
            }}
          </span>
          <span class="scan-hero__sub">
            {{
              !connection.isConnected
                ? settings.t('scan.connectFirst')
                : scanStatus || settings.t('scan.holdTag')
            }}
          </span>
        </span>
      </button>

      <div class="quick-chips">
        <button
          type="button"
          class="btn btn--outline quick-chip"
          :disabled="isBusy"
          @click="runCheckBlank"
        >
          <span v-if="checkingBlank" class="spinner spinner--sm" />
          <Sparkles v-else :size="15" />
          <span>{{ settings.t('scan.checkBlank') }}</span>
        </button>

        <button
          type="button"
          class="btn btn--outline quick-chip"
          :disabled="isBusy"
          @click="runQuickTune"
        >
          <span v-if="tuning" class="spinner spinner--sm" />
          <Activity v-else :size="15" />
          <span>{{ settings.t('scan.quickTune') }}</span>
        </button>
      </div>
    </section>

    <section v-if="scanFeedback" class="panel inline-card">
      <div class="inline-card__head">
        <div class="inline-card__title-wrap">
          <AlertCircle v-if="scanFeedback.kind === 'unparsed'" :size="18" class="icon-warn" />
          <Search v-else :size="18" class="icon-muted" />
          <div>
            <h2 class="inline-card__title">
              {{
                scanFeedback.kind === 'no-tag'
                  ? settings.t('scan.noCardTitle')
                  : settings.t('scan.unparsedTitle')
              }}
            </h2>
            <p class="inline-card__body">
              {{
                scanFeedback.kind === 'no-tag'
                  ? settings.t('scan.noCardBody')
                  : settings.t('scan.unparsedBody')
              }}
            </p>
          </div>
        </div>
        <button
          type="button"
          class="icon-btn"
          :aria-label="settings.t('common.close')"
          @click="scanFeedback = null"
        >
          <X :size="16" />
        </button>
      </div>

      <div class="inline-card__actions">
        <button
          type="button"
          class="btn btn--outline inline-card__btn"
          @click="openRawLog(scanFeedback.command, scanFeedback.raw)"
        >
          {{ settings.t('card.rawLog') }}
        </button>
        <button
          v-if="scanFeedback.kind === 'unparsed'"
          type="button"
          class="btn btn--primary inline-card__btn"
          @click="openInTerminal(scanFeedback.command)"
        >
          <Terminal :size="15" />
          {{ settings.t('card.openInTerminal') }}
        </button>
      </div>
    </section>

    <section v-if="blankResult" class="panel inline-card">
      <div class="inline-card__head">
        <div class="inline-card__title-wrap">
          <CheckCircle2
            v-if="blankResult.hf?.writable || blankResult.lf?.writable"
            :size="18"
            class="icon-success"
          />
          <Sparkles v-else :size="18" class="icon-muted" />
          <div>
            <h2 class="inline-card__title">{{ settings.t('scan.checkBlank') }}</h2>
            <p v-if="!blankResult.hf && !blankResult.lf" class="inline-card__body">
              {{ settings.t('scan.noCardBody') }}
            </p>
          </div>
        </div>
        <button
          type="button"
          class="icon-btn"
          :aria-label="settings.t('common.close')"
          @click="blankResult = null"
        >
          <X :size="16" />
        </button>
      </div>

      <div v-if="blankResult.hf || blankResult.lf" class="blank-list">
        <div v-if="blankResult.hf" class="blank-item">
          <div class="blank-item__top">
            <span class="badge badge--accent">HF</span>
            <span class="blank-item__chip">{{ blankResult.hf.chipLabel }}</span>
            <span
              class="badge"
              :class="blankResult.hf.writable ? 'badge--success' : 'badge--neutral'"
            >
              {{
                blankResult.hf.writable
                  ? settings.t('clone.writable')
                  : blankResult.hf.magicGen || 'non-magic'
              }}
            </span>
          </div>
          <div class="blank-item__meta mono">
            <span v-if="blankResult.hf.magicGen && blankResult.hf.magicGen !== 'none'">
              {{ settings.t('card.magic') }}: {{ blankResult.hf.magicGen }}
            </span>
            <span v-if="blankResult.hf.currentUid">
              {{ settings.t('card.uid') }}: {{ blankResult.hf.currentUid }}
            </span>
          </div>
        </div>

        <div v-if="blankResult.lf" class="blank-item">
          <div class="blank-item__top">
            <span class="badge badge--accent">LF</span>
            <span class="blank-item__chip">{{ blankResult.lf.chipLabel }}</span>
            <span
              class="badge"
              :class="blankResult.lf.writable ? 'badge--success' : 'badge--warning'"
            >
              {{
                blankResult.lf.writable
                  ? settings.t('clone.writable')
                  : settings.t('clone.passwordLockedBody')
              }}
            </span>
          </div>
          <div class="blank-item__meta mono">
            <span v-if="blankResult.lf.modulation">{{ blankResult.lf.modulation }}</span>
            <span v-if="blankResult.lf.recommendedCloneCmd">
              {{ blankResult.lf.recommendedCloneCmd }}
            </span>
          </div>
        </div>
      </div>

      <div class="inline-card__actions">
        <button
          type="button"
          class="btn btn--outline inline-card__btn"
          @click="openRawLog('hf 14a info / lf t55xx detect', blankResult.raw)"
        >
          {{ settings.t('card.rawLog') }}
        </button>
      </div>
    </section>

    <section v-if="tuneResult" class="panel inline-card">
      <div class="inline-card__head">
        <div class="inline-card__title-wrap">
          <Activity :size="18" class="icon-accent" />
          <div>
            <h2 class="inline-card__title">{{ settings.t('tools.tuneTitle') }}</h2>
          </div>
        </div>
        <button
          type="button"
          class="icon-btn"
          :aria-label="settings.t('common.close')"
          @click="tuneResult = null"
        >
          <X :size="16" />
        </button>
      </div>

      <div v-if="tuneResult.info" class="tune-grid">
        <div class="tune-box">
          <div class="tune-box__head">
            <span class="tune-box__label">{{ settings.t('tools.lfAntenna') }}</span>
            <span class="badge" :class="verdictBadgeClass(tuneResult.info.lfOk)">
              {{ tuneResult.info.lfVerdict }}
            </span>
          </div>
          <div class="tune-box__val mono">
            {{ formatVoltage(tuneResult.info.lfPeakV ?? tuneResult.info.lf125v) }}
          </div>
          <div v-if="tuneResult.info.lf134v !== null" class="tune-box__sub mono">
            134 kHz: {{ formatVoltage(tuneResult.info.lf134v) }}
          </div>
        </div>

        <div class="tune-box">
          <div class="tune-box__head">
            <span class="tune-box__label">{{ settings.t('tools.hfAntenna') }}</span>
            <span class="badge" :class="verdictBadgeClass(tuneResult.info.hfOk)">
              {{ tuneResult.info.hfVerdict }}
            </span>
          </div>
          <div class="tune-box__val mono">
            {{ formatVoltage(tuneResult.info.hf1356v) }}
          </div>
        </div>
      </div>

      <div class="inline-card__actions">
        <button
          type="button"
          class="btn btn--outline inline-card__btn"
          @click="openRawLog('hw tune', tuneResult.raw)"
        >
          {{ settings.t('card.rawLog') }}
        </button>
      </div>
    </section>

    <section class="recent-section">
      <div class="recent-section__head">
        <h2 class="section-title recent-section__title">{{ settings.t('scan.recentCards') }}</h2>
        <RouterLink to="/cards" class="btn btn--ghost btn--sm recent-section__all">
          <span>{{ settings.t('scan.seeAll') }}</span>
          <ArrowRight :size="14" />
        </RouterLink>
      </div>

      <div v-if="recentItems.length" class="recent-list">
        <button
          v-for="item in recentItems"
          :key="item.key"
          type="button"
          class="recent-item"
          @click="openResult(item.summary, item.rawOutput, item.command, item.savedCard)"
        >
          <span class="recent-item__icon">
            <CreditCard :size="17" />
          </span>
          <span class="recent-item__copy">
            <span class="recent-item__title truncate">{{ item.title }}</span>
            <span class="recent-item__sub mono truncate">{{ item.subtitle }}</span>
          </span>
          <span class="badge badge--accent">{{ item.band.toUpperCase() }}</span>
        </button>
      </div>

      <div v-else class="panel recent-empty">
        <p class="muted">{{ settings.t('cards.emptyBody') }}</p>
      </div>
    </section>

    <CardResultSheet
      :open="resultSheetOpen"
      :summary="resultSummary"
      :saved-card="resultSavedCard"
      :raw-output="resultRawOutput"
      :command="resultCommand"
      @close="resultSheetOpen = false"
      @clone="handleCloneFromResult"
      @emulate="resultSheetOpen = false"
    />

    <CloneWizardSheet
      :open="cloneSheetOpen"
      :source="cloneSource"
      @close="cloneSheetOpen = false"
    />

    <RawOutputDrawer
      :open="rawDrawerOpen"
      :command="rawDrawerCommand"
      :output="rawDrawerOutput"
      @close="rawDrawerOpen = false"
    />
  </div>
</template>

<style scoped>
.scan-page {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.scan-controls {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.scan-mode {
  align-self: flex-start;
}

.scan-mode .segmented__item {
  min-height: 44px;
  padding-inline: 14px;
}

.scan-hero {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 16px;
  width: 100%;
  min-height: 112px;
  padding: 20px 22px;
  border: 1px solid var(--border-accent);
  border-radius: var(--radius-xl);
  background: linear-gradient(135deg, var(--accent-dim), var(--panel));
  color: var(--text);
  text-align: left;
  overflow: hidden;
  transition:
    border-color var(--transition),
    background var(--transition),
    transform var(--transition);
}

.scan-hero:hover:not(:disabled) {
  border-color: var(--accent);
  background: linear-gradient(135deg, var(--accent-dim), var(--panel-hover));
}

.scan-hero:active:not(:disabled) {
  transform: scale(0.992);
}

.scan-hero:disabled {
  opacity: 0.65;
  cursor: not-allowed;
}

.scan-hero--offline {
  border-color: var(--border-strong);
  background: var(--panel);
}

.scan-hero__ring {
  position: absolute;
  inset: 0;
  border-radius: inherit;
  pointer-events: none;
  opacity: 0;
}

.scan-hero--scanning .scan-hero__ring {
  opacity: 1;
  border: 2px solid var(--accent);
  animation: scan-pulse 1.3s ease-out infinite;
}

@keyframes scan-pulse {
  0% {
    opacity: 0.75;
    transform: scale(0.985);
  }
  70% {
    opacity: 0.12;
    transform: scale(1.015);
  }
  100% {
    opacity: 0;
    transform: scale(1.02);
  }
}

.scan-hero__icon {
  display: grid;
  place-items: center;
  width: 56px;
  height: 56px;
  border-radius: var(--radius-lg);
  background: var(--accent-solid);
  color: var(--accent-contrast);
  flex: none;
}

.scan-hero--offline .scan-hero__icon {
  background: var(--panel-strong);
  color: var(--muted);
}

.scan-hero__copy {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.scan-hero__title {
  font-size: 18px;
  font-weight: 600;
  letter-spacing: -0.01em;
  color: var(--text);
}

.scan-hero__sub {
  font-size: 13px;
  color: var(--text-soft);
  line-height: 1.4;
}

.quick-chips {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.quick-chip {
  min-height: 44px;
}

.inline-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 14px 16px;
}

.inline-card__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.inline-card__title-wrap {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  min-width: 0;
}

.inline-card__title {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--text);
}

.inline-card__body {
  margin-top: 3px;
  font-size: 12.5px;
  color: var(--muted);
  line-height: 1.45;
}

.inline-card__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.inline-card__btn {
  min-height: 44px;
}

.icon-warn {
  color: var(--warning);
  flex: none;
  margin-top: 2px;
}

.icon-success {
  color: var(--success);
  flex: none;
  margin-top: 2px;
}

.icon-accent {
  color: var(--accent);
  flex: none;
  margin-top: 2px;
}

.icon-muted {
  color: var(--muted);
  flex: none;
  margin-top: 2px;
}

.blank-list,
.tune-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 10px;
}

.blank-item,
.tune-box {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel-inset);
}

.blank-item__top,
.tune-box__head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  justify-content: space-between;
}

.blank-item__chip {
  font-size: 13px;
  font-weight: 600;
  color: var(--text);
  margin-right: auto;
}

.blank-item__meta {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: 11.5px;
  color: var(--muted);
  word-break: break-word;
}

.tune-box__label {
  font-size: 12px;
  font-weight: 600;
  color: var(--text-soft);
}

.tune-box__val {
  font-size: 14px;
  font-weight: 600;
  color: var(--text);
}

.tune-box__sub {
  font-size: 11.5px;
  color: var(--muted);
}

.recent-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.recent-section__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.recent-section__title {
  margin-bottom: 0;
}

.recent-section__all {
  min-height: 44px;
}

.recent-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.recent-item {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  min-height: 56px;
  padding: 10px 14px;
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--panel);
  text-align: left;
  transition:
    background var(--transition),
    border-color var(--transition);
}

.recent-item:hover {
  background: var(--panel-hover);
  border-color: var(--border-strong);
}

.recent-item__icon {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  border-radius: var(--radius-sm);
  background: var(--panel-strong);
  color: var(--accent);
  flex: none;
}

.recent-item__copy {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}

.recent-item__title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text);
}

.recent-item__sub {
  font-size: 11.5px;
  color: var(--muted);
}

.recent-empty {
  padding: 16px;
  font-size: 12.5px;
}

@media (max-width: 640px) {
  .scan-mode {
    width: 100%;
  }

  .scan-hero {
    justify-content: flex-start;
  }
}
</style>
