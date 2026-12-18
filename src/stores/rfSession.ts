import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import * as pm3Runner from '@/services/pm3Runner'
import { setKeepScreenOn } from '@/services/backend'
import { stripAnsi } from '@/utils/ansi'
import { parseAutopwnOutput, parseMfkey32Output, type CardSummary } from '@/parsers'
import { useCardsStore } from './cards'
import { errorMessage } from '@/utils/format'

export type RfSessionKind = 'emulate' | 'sniff' | 'mfkey32' | 'autopwn'

export interface RfSessionState {
  kind: RfSessionKind
  title: string
  subtitle: string
  command: string
  startedAt: number
  events: string[]
  rawOutput: string
  hits: number
  recoveredKeys: string[]
  dumpFile?: string
  keyFile?: string
  finished: boolean
  stopping: boolean
  wakeLocked: boolean
  error?: string
  card?: CardSummary
}

export function buildEmulateCommands(card: CardSummary): { prep?: string; sim: string } | null {
  const cleanUid = card.uid.replace(/[^0-9A-Fa-f]/g, '')
  switch (card.protocol) {
    case 'em410x': {
      const id = card.rawHex || cleanUid
      return id ? { sim: `lf em 410x sim --id ${id}` } : null
    }
    case 'hid': {
      if (card.rawHex) return { sim: `lf hid sim -r ${card.rawHex}` }
      if (card.fc && card.cn) return { sim: `lf hid sim -w H10301 --fc ${card.fc} --cn ${card.cn}` }
      return cleanUid ? { sim: `lf hid sim -r ${cleanUid}` } : null
    }
    case 'mfc': {
      const sizeFlag = card.sizeLabel?.includes('4K')
        ? '--4k'
        : card.sizeLabel?.includes('2K')
          ? '--2k'
          : card.sizeLabel?.toLowerCase().includes('mini')
            ? '--mini'
            : '--1k'
      if (card.dumpFile) {
        return {
          prep: `hf mf eload -f ${card.dumpFile}`,
          sim: `hf mf sim ${sizeFlag}${cleanUid ? ` -u ${cleanUid}` : ''}`,
        }
      }
      return cleanUid ? { sim: `hf mf sim ${sizeFlag} -u ${cleanUid}` } : null
    }
    case 'mfu': {
      if (card.dumpFile) {
        return {
          prep: `hf mfu eload -f ${card.dumpFile}`,
          sim: 'hf mfu sim -t 2',
        }
      }
      return cleanUid ? { sim: `hf 14a sim -t 2 -u ${cleanUid}` } : null
    }
    case 'iclass': {
      if (card.dumpFile) {
        return {
          prep: `hf iclass eload -f ${card.dumpFile}`,
          sim: 'hf iclass sim -t 0',
        }
      }
      return cleanUid ? { sim: `hf iclass sim -t 0 -u ${cleanUid}` } : null
    }
    case 'iso15693': {
      return cleanUid ? { sim: `hf 15 sim -u ${cleanUid}` } : null
    }
    case 'iso14443b':
    case 'calypso': {
      return cleanUid ? { sim: `hf 14b sim -u ${cleanUid}` } : null
    }
    case 'iso14443a':
    case 'desfire': {
      return cleanUid ? { sim: `hf 14a sim -t 1 -u ${cleanUid}` } : null
    }
    default:
      return cleanUid ? { sim: `hf 14a sim -t 1 -u ${cleanUid}` } : null
  }
}

export const useRfSessionStore = defineStore('rfSession', () => {
  const cards = useCardsStore()

  const active = ref<RfSessionState | null>(null)
  const sheetOpen = ref(false)
  const now = ref(Date.now())
  let tickTimer: number | null = null

  const isRunning = computed(() => Boolean(active.value && !active.value.finished))
  const elapsedSeconds = computed(() => {
    if (!active.value) return 0
    return Math.max(0, Math.floor((now.value - active.value.startedAt) / 1000))
  })

  function startClock() {
    stopClock()
    now.value = Date.now()
    tickTimer = window.setInterval(() => {
      now.value = Date.now()
    }, 1000)
  }

  function stopClock() {
    if (tickTimer !== null) {
      window.clearInterval(tickTimer)
      tickTimer = null
    }
  }

  function appendOutput(chunk: string) {
    if (!active.value) return
    const clean = stripAnsi(chunk)
    active.value.rawOutput += clean
    const lines = clean
      .split(/\r?\n/)
      .map((l) => l.trim())
      .filter(Boolean)
    if (!lines.length) return

    active.value.events = [...active.value.events, ...lines].slice(-120)

    for (const line of lines) {
      if (/\b(auth|read|write|uid|select|apdu|nonce|hit|reader)\b/i.test(line)) {
        active.value.hits += 1
      }
      const keyMatch = line.match(/found\s+(?:valid\s+)?key(?:\s+[AB])?[:\s]+([0-9A-Fa-f]{12})/i) ??
        line.match(/([0-9A-Fa-f]{12})\s*\(found\)/i)
      if (keyMatch) {
        const keyHex = keyMatch[1].toUpperCase()
        if (!active.value.recoveredKeys.includes(keyHex)) {
          active.value.recoveredKeys = [...active.value.recoveredKeys, keyHex]
        }
      }
    }
  }

  async function runStreamingSession(
    initial: Omit<RfSessionState, 'startedAt' | 'events' | 'rawOutput' | 'hits' | 'recoveredKeys' | 'finished' | 'stopping' | 'wakeLocked'>,
    prepCommand?: string,
  ) {
    active.value = {
      ...initial,
      startedAt: Date.now(),
      events: [],
      rawOutput: '',
      hits: 0,
      recoveredKeys: [],
      finished: false,
      stopping: false,
      wakeLocked: true,
    }
    sheetOpen.value = true
    startClock()
    await setKeepScreenOn(true).catch(() => {})

    try {
      if (prepCommand) {
        active.value.events.push(`> ${prepCommand}`)
        const prepRes = await pm3Runner.runCommand(prepCommand, 30000)
        appendOutput(prepRes.output)
        if (prepRes.status !== 0 && /error|failed|cannot open/i.test(prepRes.output)) {
          throw new Error(prepRes.output.trim() || `Command failed: ${prepCommand}`)
        }
      }

      active.value.events.push(`> ${initial.command}`)
      const result = await pm3Runner.runStream(initial.command, (chunk) => {
        appendOutput(chunk)
      })
      if (!active.value.rawOutput && result.output) {
        appendOutput(result.output)
      }

      if (initial.kind === 'autopwn') {
        const parsed = parseAutopwnOutput(active.value.rawOutput)
        if (parsed.ok && parsed.data) {
          active.value.dumpFile = parsed.data.dumpJsonFile
          active.value.keyFile = parsed.data.keyFile
          if (initial.card) {
            await cards.saveCard({
              ...initial.card,
              keysFound: parsed.data.keysFound,
              keysTotal: parsed.data.keysTotal,
              dumpFile: parsed.data.dumpJsonFile ?? initial.card.dumpFile,
              keyFile: parsed.data.keyFile ?? initial.card.keyFile,
            })
          }
        }
      } else if (initial.kind === 'mfkey32') {
        const parsed = parseMfkey32Output(active.value.rawOutput)
        if (parsed.ok && parsed.data) {
          active.value.hits = Math.max(active.value.hits, parsed.data.hits)
          for (const k of parsed.data.keys) {
            const label = `S${k.sector} ${k.keyType}: ${k.key}`
            if (!active.value.recoveredKeys.includes(label)) {
              active.value.recoveredKeys = [...active.value.recoveredKeys, label]
            }
          }
        }
      }
    } catch (err) {
      if (active.value) {
        active.value.error = errorMessage(err)
      }
    } finally {
      stopClock()
      await setKeepScreenOn(false).catch(() => {})
      if (active.value) {
        active.value.finished = true
        active.value.stopping = false
        active.value.wakeLocked = false
      }
    }
  }

  async function startEmulate(card: CardSummary) {
    const cmds = buildEmulateCommands(card)
    if (!cmds) {
      throw new Error('Emulation is not supported for this card format.')
    }
    await runStreamingSession(
      {
        kind: 'emulate',
        title: card.protocolLabel,
        subtitle: card.uid || `${card.fc ?? ''}/${card.cn ?? ''}`,
        command: cmds.sim,
        card,
      },
      cmds.prep,
    )
  }

  async function startSniff(mode: '14a' | 'mf' | 'iclass' | 'lf') {
    const cmdMap = {
      '14a': 'hf 14a sniff',
      mf: 'hf mf sniff',
      iclass: 'hf iclass sniff',
      lf: 'lf sniff',
    }
    await runStreamingSession({
      kind: 'sniff',
      title: `Sniff (${mode.toUpperCase()})`,
      subtitle: cmdMap[mode],
      command: cmdMap[mode],
    })
  }

  async function startMfkey32(uid: string, size: '1k' | '4k' | '2k' | 'mini' = '1k') {
    const cleanUid = uid.replace(/[^0-9A-Fa-f]/g, '')
    const command = `hf mf sim --${size}${cleanUid ? ` -u ${cleanUid}` : ''} -i -x`
    await runStreamingSession({
      kind: 'mfkey32',
      title: 'MFKey32 Reader Attack',
      subtitle: cleanUid ? `UID ${cleanUid}` : size.toUpperCase(),
      command,
    })
  }

  async function startAutopwn(card: CardSummary, dictionary = 'mfc_default_keys') {
    const sizeFlag = card.sizeLabel?.includes('4K')
      ? '--4k'
      : card.sizeLabel?.includes('2K')
        ? '--2k'
        : card.sizeLabel?.toLowerCase().includes('mini')
          ? '--mini'
          : '--1k'
    const command = `hf mf autopwn ${sizeFlag} -f ${dictionary}`
    await runStreamingSession({
      kind: 'autopwn',
      title: 'MIFARE Classic Key Recovery',
      subtitle: card.uid,
      command,
      card,
    })
  }

  async function stop() {
    if (!active.value || active.value.finished || active.value.stopping) return
    active.value.stopping = true
    try {
      await pm3Runner.stopActive()
    } catch {
      /* ignore if stream already ended */
    }
  }

  async function saveTrace(name: string): Promise<string> {
    const clean = name.trim().replace(/[^A-Za-z0-9._-]+/g, '-') || `trace-${Date.now()}`
    const cmd = `trace save -f ${clean}`
    const res = await pm3Runner.runCommand(cmd, 20000)
    if (active.value) {
      active.value.rawOutput += `\n> ${cmd}\n${res.output}`
      active.value.events = [...active.value.events, `Saved trace: ${clean}`]
    }
    return res.output
  }

  function dismiss() {
    if (active.value && !active.value.finished) return
    active.value = null
    sheetOpen.value = false
  }

  return {
    active,
    sheetOpen,
    isRunning,
    elapsedSeconds,
    startEmulate,
    startSniff,
    startMfkey32,
    startAutopwn,
    stop,
    saveTrace,
    dismiss,
  }
})
