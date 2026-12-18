import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import {
  deletePath,
  exportFilesZip,
  isAndroid,
  listDir,
  pickExportDirectory,
  readFile,
  shareFile,
  writeWorkspaceText,
} from '@/services/backend'
import { parseJsonDump, type CardProtocol, type CardSummary } from '@/parsers'
import { useSettingsStore } from './settings'
import { useToastStore } from './toast'
import { errorMessage } from '@/utils/format'

export const CARDS_INDEX_PATH = '.pm3-cards.json'

export interface SavedCard {
  id: string
  name: string
  engagement: string
  notes: string
  createdAt: number
  updatedAt: number
  summary: CardSummary
  rawOutput?: string
}

function makeCardId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  return `card-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
}

function inferProtocolFromDump(fileType: string, fileName: string): { protocol: CardProtocol; label: string; band: 'hf' | 'lf' } {
  const ft = fileType.toLowerCase()
  const fn = fileName.toLowerCase()
  if (ft.includes('mfc') || fn.includes('hf-mf-') || fn.includes('hf_mf')) {
    return { protocol: 'mfc', label: 'MIFARE Classic', band: 'hf' }
  }
  if (ft.includes('mfu') || fn.includes('hf-mfu')) {
    return { protocol: 'mfu', label: 'MIFARE Ultralight / NTAG', band: 'hf' }
  }
  if (ft.includes('iclass') || fn.includes('iclass')) {
    return { protocol: 'iclass', label: 'iCLASS', band: 'hf' }
  }
  if (ft.includes('calypso') || fn.includes('calypso')) {
    return { protocol: 'calypso', label: 'Calypso', band: 'hf' }
  }
  if (ft.includes('14b')) {
    return { protocol: 'iso14443b', label: 'ISO 14443-B', band: 'hf' }
  }
  if (ft.includes('15')) {
    return { protocol: 'iso15693', label: 'ISO 15693', band: 'hf' }
  }
  if (ft.includes('t55')) {
    return { protocol: 't5577', label: 'T5577', band: 'lf' }
  }
  return { protocol: 'unknown', label: fileType || 'Card dump', band: 'hf' }
}

export function defaultCardName(summary: CardSummary): string {
  if (summary.fc && summary.cn) return `${summary.protocolLabel} · FC ${summary.fc} CN ${summary.cn}`
  if (summary.uid) return `${summary.protocolLabel} · ${summary.uid}`
  return summary.protocolLabel
}

export const useCardsStore = defineStore('cards', () => {
  const settings = useSettingsStore()
  const toast = useToastStore()

  const cards = ref<SavedCard[]>([])
  const recentScans = ref<Array<{ summary: CardSummary; raw: string; scannedAt: number }>>([])
  const loading = ref(false)
  const loaded = ref(false)

  const engagements = computed(() => {
    const tags = new Set<string>()
    for (const card of cards.value) {
      if (card.engagement.trim()) tags.add(card.engagement.trim())
    }
    return [...tags].sort((a, b) => a.localeCompare(b))
  })

  async function persist(): Promise<void> {
    await writeWorkspaceText(CARDS_INDEX_PATH, JSON.stringify({ version: 1, cards: cards.value }, null, 2))
  }

  function addRecentScan(summary: CardSummary, raw: string) {
    recentScans.value = [
      { summary, raw, scannedAt: Date.now() },
      ...recentScans.value.filter(
        (item) => !(item.summary.uid === summary.uid && item.summary.protocol === summary.protocol),
      ),
    ].slice(0, 6)
  }

  async function discoverWorkspaceDumps() {
    try {
      const listing = await listDir('', 'workspace')
      const indexedDumps = new Set(
        cards.value.map((c) => c.summary.dumpFile).filter((v): v is string => Boolean(v)),
      )
      let added = false
      for (const entry of listing.entries) {
        if (entry.isDir || entry.extension !== 'json') continue
        if (entry.name.startsWith('.pm3-') || indexedDumps.has(entry.path)) continue
        try {
          const file = await readFile(entry.path, 'text', 'workspace')
          const parsed = parseJsonDump(file.content, entry.name)
          if (!parsed.ok || !parsed.data || !parsed.data.uid) continue
          const info = inferProtocolFromDump(parsed.data.fileType, entry.name)
          const keysFound = parsed.data.sectors?.filter((s) => s.keyA || s.keyB).length
          const keysTotal = parsed.data.sectors?.length
          const summary: CardSummary = {
            band: info.band,
            protocol: info.protocol,
            protocolLabel: info.label,
            uid: parsed.data.uid,
            atqa: parsed.data.atqa,
            sak: parsed.data.sak,
            chipType: parsed.data.chipType,
            keysFound,
            keysTotal,
            dumpFile: entry.path,
          }
          cards.value.unshift({
            id: makeCardId(),
            name: defaultCardName(summary),
            engagement: '',
            notes: '',
            createdAt: entry.modified ? entry.modified * 1000 : Date.now(),
            updatedAt: entry.modified ? entry.modified * 1000 : Date.now(),
            summary,
          })
          indexedDumps.add(entry.path)
          added = true
        } catch {
          /* skip unreadable non-dump JSON files */
        }
      }
      if (added) {
        cards.value.sort((a, b) => b.updatedAt - a.updatedAt)
        await persist().catch(() => {})
      }
    } catch {
      /* ignore workspace discovery failures */
    }
  }

  async function init(force = false) {
    if (loaded.value && !force) return
    loading.value = true
    try {
      try {
        const result = await readFile(CARDS_INDEX_PATH, 'text', 'workspace')
        const parsed = JSON.parse(result.content) as { cards?: SavedCard[] }
        if (Array.isArray(parsed.cards)) {
          cards.value = parsed.cards
        }
      } catch {
        // Index file may not exist yet on fresh install.
      }
      await discoverWorkspaceDumps()
      loaded.value = true
    } finally {
      loading.value = false
    }
  }

  async function saveCard(
    summary: CardSummary,
    options: { name?: string; engagement?: string; notes?: string; rawOutput?: string } = {},
  ): Promise<SavedCard> {
    if (!loaded.value) await init()
    const now = Date.now()
    const existing = cards.value.find(
      (card) =>
        (summary.dumpFile && card.summary.dumpFile === summary.dumpFile) ||
        (card.summary.protocol === summary.protocol &&
          card.summary.uid.replace(/\s+/g, '').toUpperCase() ===
            summary.uid.replace(/\s+/g, '').toUpperCase() &&
          Boolean(summary.uid)),
    )

    if (existing) {
      existing.summary = { ...existing.summary, ...summary }
      if (options.name?.trim()) existing.name = options.name.trim()
      if (options.engagement !== undefined) existing.engagement = options.engagement.trim()
      if (options.notes !== undefined) existing.notes = options.notes
      if (options.rawOutput) existing.rawOutput = options.rawOutput
      existing.updatedAt = now
      cards.value = [existing, ...cards.value.filter((c) => c.id !== existing.id)]
      await persist()
      return existing
    }

    const engagement = options.engagement?.trim() ?? settings.activeEngagement
    const card: SavedCard = {
      id: makeCardId(),
      name: options.name?.trim() || defaultCardName(summary),
      engagement,
      notes: options.notes?.trim() ?? '',
      createdAt: now,
      updatedAt: now,
      summary: { ...summary },
      rawOutput: options.rawOutput,
    }
    cards.value = [card, ...cards.value]
    if (engagement) settings.setActiveEngagement(engagement)
    await persist()
    return card
  }

  async function updateCard(
    id: string,
    patch: Partial<Pick<SavedCard, 'name' | 'engagement' | 'notes' | 'summary'>>,
  ): Promise<void> {
    const target = cards.value.find((card) => card.id === id)
    if (!target) return
    if (patch.name !== undefined) target.name = patch.name.trim() || defaultCardName(target.summary)
    if (patch.engagement !== undefined) target.engagement = patch.engagement.trim()
    if (patch.notes !== undefined) target.notes = patch.notes
    if (patch.summary !== undefined) target.summary = { ...target.summary, ...patch.summary }
    target.updatedAt = Date.now()
    await persist()
  }

  async function deleteCard(id: string, deleteFiles = false): Promise<void> {
    const target = cards.value.find((card) => card.id === id)
    if (!target) return
    if (deleteFiles) {
      const filesToDelete = [target.summary.dumpFile, target.summary.keyFile].filter(
        (v): v is string => Boolean(v),
      )
      for (const path of filesToDelete) {
        await deletePath(path).catch(() => {})
      }
    }
    cards.value = cards.value.filter((card) => card.id !== id)
    await persist()
  }

  function findBySummary(summary: CardSummary): SavedCard | null {
    const normalizedUid = summary.uid.replace(/\s+/g, '').toUpperCase()
    return (
      cards.value.find(
        (card) =>
          (summary.dumpFile && card.summary.dumpFile === summary.dumpFile) ||
          (card.summary.protocol === summary.protocol &&
            card.summary.uid.replace(/\s+/g, '').toUpperCase() === normalizedUid &&
            Boolean(normalizedUid)),
      ) ?? null
    )
  }

  async function exportEngagement(tag: string, wipeAfter = false): Promise<boolean> {
    const targetCards = tag
      ? cards.value.filter((c) => c.engagement.trim().toLowerCase() === tag.trim().toLowerCase())
      : [...cards.value]
    if (!targetCards.length) return false

    const paths = new Set<string>([CARDS_INDEX_PATH])
    for (const card of targetCards) {
      if (card.summary.dumpFile) paths.add(card.summary.dumpFile)
      if (card.summary.keyFile) paths.add(card.summary.keyFile)
    }

    let destination: string | undefined
    if (!isAndroid) {
      const picked = await pickExportDirectory()
      if (!picked) return false
      destination = picked
    }

    const slug = (tag || 'all-cards').replace(/[^A-Za-z0-9._-]+/g, '-')
    const result = await exportFilesZip([...paths], `engagement-${slug}.zip`, destination)

    if (isAndroid) {
      await shareFile(result.path, 'application/zip', result.name).catch((err) => {
        toast.error(settings.t('files.exportFailed'), errorMessage(err))
      })
    } else {
      toast.success(settings.t('files.exportSuccess'), result.path)
    }

    if (wipeAfter) {
      const ids = targetCards.map((c) => c.id)
      for (const id of ids) {
        await deleteCard(id, true)
      }
    }
    return true
  }

  return {
    cards,
    recentScans,
    engagements,
    loading,
    loaded,
    init,
    discoverWorkspaceDumps,
    addRecentScan,
    saveCard,
    updateCard,
    deleteCard,
    findBySummary,
    exportEngagement,
  }
})
