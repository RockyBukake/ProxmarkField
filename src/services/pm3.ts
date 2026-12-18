import { invoke } from '@tauri-apps/api/core'
import { listen } from '@tauri-apps/api/event'
import { isTauri } from './backend'
import { mockSetConnected } from './mockBackend'
import { stripAnsi } from '@/utils/ansi'

export interface SessionInfo {
  open: boolean
  offline: boolean
  port: string
  version: string
}

export interface CommandOutput {
  status: number
  output: string
  durationMs: number
}

interface OutputChunk {
  chunk: string
}

export const MOCK_CLIENT_VERSION = 'Iceman/HEAD/v4.23346-227-gd596fe6b0'

let mockSession: SessionInfo = { open: false, offline: false, port: '', version: MOCK_CLIENT_VERSION }

const delay = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms))

function matchesCmd(normalized: string, prefix: string): boolean {
  return normalized === prefix || normalized.startsWith(`${prefix} `)
}

function mockOutput(command: string): string {
  const normalized = command.trim().replace(/\s+/g, ' ')
  if (normalized === 'hw version' || normalized === 'hw ver') {
    return [
      ' [ Proxmark3 RFID instrument ]',
      '',
      ' [ CLIENT ]',
      `  client: ${MOCK_CLIENT_VERSION}`,
      '  compiler: GCC 14.2.0 (MinGW-w64)',
      '  platform: x86_64 / Windows',
      '',
      ' [ ARM ]',
      '  bootrom: v4.23346-227-gd596fe6b0',
      '  firmware: v4.23346-227-gd596fe6b0',
      '  target: PM3 GENERIC',
      '  MCU: AT91SAM7S512',
      '  memory: 512 KB flash / 64 KB SRAM',
      '  protocol: 4.23346',
      '',
      ' [ Hardware ]',
      '  Proxmark3 with Bluetooth bridge',
      '  FPGA: Spartan-6 XC6SLX25',
      '  LF antenna: 125 kHz / 134 kHz',
      '  HF antenna: 13.56 MHz',
      '',
      ' [ Done ]',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hw status')) {
    return [
      '[=] --- Hardware ---',
      '[=]  Firmware................. PM3 GENERIC',
      '[=]  Bootrom.................. v4.23346',
      '[=]  Target................... PM3 GENERIC',
      '[=]  MCU...................... AT91SAM7S512',
      '[=]  FPGA..................... Spartan-6',
      '[=]  Protocol................. 4.23346',
      '[=]  Bluetooth................ present',
      '[=] Battery',
      '[=]   Charge.............. 78 %  3.98 V  28.5 C  discharging 145 mA, ~2 h 40 min left',
      '[=]   Capacity............ 320 / 415 mAh, health 83 %',
      '[+] Hardware status: OK',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hw tune')) {
    return [
      '[=] ---------- Reminder ------------------------',
      '[=] `hw tune` doesn\'t actively tune your antennas,',
      '[=] it\'s only informative.',
      '[=] Measuring antenna characteristics, please wait...',
      '[=] LF antenna: 29.48 V @ 125.00 kHz',
      '[=] LF antenna: 24.12 V @ 134.00 kHz',
      '[=] LF optimal: 31.05 V @ 126.32 kHz',
      '[=] Approx. Q factor (*): 11.4 by peak voltage',
      '[=] LF antenna............ ok',
      '[=] HF antenna: 26.80 V @ 13.56 MHz',
      '[=] Approx. Q factor (*): 15.2 by peak voltage',
      '[+] HF antenna ( ok )',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hw ping')) return '[+] ping ok'
  if (matchesCmd(normalized, 'hw standalone')) {
    return [
      '[=] Entering standalone mode...',
      '[=] Standalone module: LF_HIDBRUTE / HF_14ASNIFF',
      '[+] Standalone mode started (press button on Proxmark to stop)',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'help')) {
    return [
      ' [ Proxmark3 command reference ]',
      '',
      '  General................. help, hw, data, exit, quit',
      '  High frequency.......... hf search, hf 14a, hf mf, hf iclass, hf mfu, hf 15, hf calypso',
      '  Low frequency........... lf search, lf em, lf hid, lf t55xx, lf sniff',
      '  Proxmark5 BWM........... pm5 bwm info, pm5 bwm wifi status, pm5 bwm ble status, pm5 bwm idle',
      '  Scripting............... script run, lua, python',
      '  Traces.................. trace list, trace save, trace load',
      '',
      '  Use "help <command>" for detailed usage.',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hf search')) {
    return [
      '[=] Checking for known tags...',
      '[=] ',
      '[+] Valid ISO 14443-A tag found',
      '[+] UID: A1 B2 C3 D4',
      '[+] ATQA: 00 04',
      '[+] SAK: 08',
      '[+] TYPE: MIFARE Classic 1K',
      '[+] MANUFACTURER: NXP Semiconductors',
      '',
      '[+] Done!',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'lf search')) {
    return [
      '[=] Checking for known tags...',
      '[=] ',
      '[+] [H10301  ] HID H10301 26-bit  FC: 104  CN: 48291',
      '[=] raw: 00000000002004d0bcd3',
      '[+] Valid HID Prox ID found!',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hf 14a info')) {
    return [
      '[+]  UID: A1 B2 C3 D4',
      '[+] ATQA: 00 04',
      '[+]  SAK: 08 [2]',
      '[+] Possible types: MIFARE Classic 1K',
      '[=] proprietary non iso14443-4 card found, RATS not supported',
      '[+] Prng detection..... weak',
      '[+] Magic capabilities... Gen 1a',
      '[?] Hint: try `hf mf` commands',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hf 14a ndefread')) {
    return [
      '[=] Reading NDEF record from ISO 14443-A tag...',
      '[+] NDEF Message: 1 record (34 bytes)',
      '[+] Record #1: TNF=0x01 (Well Known) Type="U" (URI)',
      '[+]   Payload: https://proxmark.org',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hf 14a sniff')) {
    return [
      '[=] Sniffing ISO 14443-A traffic... (press button or Enter to stop)',
      '[+] Trace length: 428 bytes (14 frames)',
      '[=] Hint: use `hf 14a list` or `trace save` to inspect/save trace',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'lf sniff')) {
    return [
      '[=] Sampling LF antenna... (press button or Enter to stop)',
      '[+] Captured 40000 samples (500 ms @ 125 kHz)',
      '[=] Hint: use `data plot` or `trace save` to save samples',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'trace save')) {
    return [
      '[=] Saving trace buffer...',
      '[+] Saved 182 bytes to trace-20261028-2214.trace',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hf calypso info')) {
    return [
      '[=] Selecting Calypso application (1TIC.ICA)...',
      '[+]  UID: 01 23 45 67 89 AB CD EF',
      '[+]  ATS: 78 77 B1 02 4A 43 59 50 00',
      '[+] Card type.......... Calypso (ISO 14443-4 / 7816)',
      '[+] Network ID......... 250902',
      '[+] Serial number...... 0123456789ABCDEF',
      '[+] Environment........ End date 2029-12-31, Holder: Standard',
      '[+] Contracts (1)...... Active Monthly Pass (2026-10-01 .. 2026-10-31)',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hf calypso dump')) {
    return [
      '[=] Dumping Calypso card files...',
      '[+] Read ICC (0002): 29 bytes',
      '[+] Read Environment (2001): 29 bytes',
      '[+] Read Events (2010): 29 bytes x 3',
      '[+] Read Contracts (2020): 29 bytes x 2',
      '[+] Saved Calypso dump to hf-calypso-01234567-dump.json',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hf mf autopwn')) {
    return [
      '[=] Executing autopwn on MIFARE Classic 1K',
      '[=] Sector 0 key A... FFFFFFFFFFFF (found)',
      '[=] Sector 1 key A... A0A1A2A3A4A5 (found)',
      '[=] Sector 2 key A... D3F7D3F7D3F7 (found)',
      '[=] Sector 3 key B... FFFFFFFFFFFF (found)',
      '[+] Found 4/4 sector keys',
      '[+] Dump saved to hf-mf-A1B2C3D4-dump.bin',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hf mf cload')) {
    return [
      '[=] Loading dump into magic Gen1a card...',
      '[+] Loaded 64 blocks from hf-mf-A1B2C3D4-dump.bin',
      '[+] Magic card write complete!',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hf mf restore')) {
    return [
      '[=] Restoring MIFARE Classic 1K dump...',
      '[+] Loaded keys and 64 blocks from hf-mf-A1B2C3D4-dump.bin',
      '[+] Wrote 64/64 blocks successfully',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hf mf eload')) {
    return [
      '[=] Loading dump into emulator memory...',
      '[+] Loaded 1024 bytes (64 blocks) into emulator memory',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hf mf sim')) {
    if (normalized.includes(' -x') || normalized.includes(' --atk')) {
      return [
        '[=] Simulating MIFARE Classic 1K (UID A1 B2 C3 D4) in reader attack mode...',
        '[+] Collected nonces for sector 0 key A',
        '[+] uid: A1B2C3D4  nt: 8E2A11C4  nr0: 1F3B4A59  ar0: 9C7D22E1  nr1: 6A4E9102  ar1: 3B18C4F0',
        '[+] mfkey32v2: Found key A for sector 0: A0A1A2A3A4A5',
        '[+] Reader attack finished!',
      ].join('\n')
    }
    return [
      '[=] Simulating MIFARE Classic 1K (UID A1 B2 C3 D4)...',
      '[+] Emulation started (press button on Proxmark to exit)',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hf mfu dump')) {
    return [
      '[=] Reading MIFARE Ultralight / NTAG pages...',
      '[+] UID: 04 A1 B2 C3 D4 E5 F6',
      '[+] Read 45 pages (180 bytes)',
      '[+] Dump saved to hf-mfu-04A1B2C3D4E5F6-dump.bin',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hf iclass dump')) {
    return [
      '[=] Dumping iCLASS card...',
      '[+] CSN: 1A 2B 3C 4D 5E 6F 70 81',
      '[+] Read 32 blocks (256 bytes)',
      '[+] Dump saved to hf-iclass-1A2B3C4D5E6F7081-dump.bin',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'hf 15 dump')) {
    return [
      '[=] Reading ISO 15693 tag memory...',
      '[+] UID: E0 04 01 50 12 34 56 78',
      '[+] Read 28 blocks (112 bytes)',
      '[+] Dump saved to hf-15-E004015012345678-dump.bin',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'lf t55xx detect')) {
    return [
      '[=] Detecting T55xx configuration...',
      '[+] Chip type......... T55x7',
      '[+] Modulation........ ASK',
      '[+] Bit rate.......... RF/32',
      '[+] Inverted.......... No',
      '[+] Offset............ 33',
      '[+] Seq. terminator... No',
      '[+] Block0............ 000880E0',
      '[+] Password set...... No',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'lf t55xx chk')) {
    return [
      '[=] Checking default T55xx passwords...',
      '[+] Found valid password: [ 51243648 ]',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'lf t55xx wipe')) {
    return [
      '[=] Wiping T55xx tag to factory defaults...',
      '[+] T55xx tag wiped (Block 0 = 0x000880E0)',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'lf em 410x clone')) {
    return [
      '[=] Preparing to clone EM410x to T55x7...',
      '[+] Cloned EM410x ID: 0102030405 to T55x7',
      '[+] Done!',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'lf em 410x sim')) {
    return [
      '[=] Simulating EM410x ID: 0102030405...',
      '[+] Simulation active (press button on Proxmark to stop)',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'lf hid clone')) {
    return [
      '[=] Cloning HID Prox tag to T55x7...',
      '[+] [H10301  ] HID H10301 26-bit  FC: 104  CN: 48291',
      '[+] Cloned successfully to T55x7!',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'lf hid sim')) {
    return [
      '[=] Simulating HID Prox [H10301] FC: 104 CN: 48291...',
      '[+] Simulation active (press button on Proxmark to stop)',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'pm5 bwm info')) {
    return [
      '[=] --- Proxmark5 BWM ---',
      '[=]  Module............ ESP32-C6 BWM',
      '[=]  Firmware.......... bwm-v1.4.0',
      '[=]  WiFi.............. connected (192.168.4.1)',
      '[=]  BLE............... advertising (PM5-BWM-4A21)',
      '[+] BWM status: OK',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'pm5 bwm wifi status')) {
    return [
      '[=] --- BWM WiFi ---',
      '[=]  Mode.............. AP+STA',
      '[=]  SSID.............. Proxmark5-BWM',
      '[=]  IP................ 192.168.4.1',
      '[+] WiFi active',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'pm5 bwm ble status')) {
    return [
      '[=] --- BWM BLE ---',
      '[=]  State............. advertising',
      '[=]  Name.............. PM5-BWM-4A21',
      '[=]  MTU............... 247',
      '[+] BLE ready',
    ].join('\n')
  }
  if (matchesCmd(normalized, 'pm5 bwm idle')) {
    return [
      '[=] Updating BWM idle sleep timeout...',
      '[+] BWM idle timeout configured',
    ].join('\n')
  }
  if (normalized === 'exit' || normalized === 'quit') return '[=] Session will close after this command.'
  if (normalized === '') return ''
  return `[!] unknown command: ${normalized}\n[=] type "help" for a list of commands`
}

function mockChunks(output: string): string[] {
  const lines = output.split('\n')
  const chunks: string[] = []
  for (const [index, line] of lines.entries()) {
    const prefix = line.startsWith('[+]')
      ? '\x1b[32m'
      : line.startsWith('[=]')
        ? '\x1b[36m'
        : line.startsWith('[!]')
          ? '\x1b[31m'
          : ''
    chunks.push(`${prefix}${line}\x1b[0m${index === lines.length - 1 ? '' : '\r\n'}`)
  }
  return chunks
}

export async function connect(port?: string | null): Promise<SessionInfo> {
  if (!isTauri) {
    await delay(900)
    if (!port) throw new Error('Select a serial port or Bluetooth device first.')
    mockSession = { open: true, offline: false, port, version: MOCK_CLIENT_VERSION }
    mockSetConnected(true)
    return { ...mockSession }
  }
  return invoke<SessionInfo>('plugin:proxmark3|connect', { port: port ?? null })
}

export async function disconnect(): Promise<SessionInfo> {
  if (!isTauri) {
    await delay(280)
    mockSession = { open: false, offline: false, port: '', version: MOCK_CLIENT_VERSION }
    mockSetConnected(false)
    return { ...mockSession }
  }
  return invoke<SessionInfo>('plugin:proxmark3|disconnect')
}

export async function execute(command: string): Promise<CommandOutput> {
  if (!isTauri) {
    await delay(320)
    if (!mockSession.open) throw new Error('No Proxmark3 session is open')
    const started = performance.now()
    const raw = mockOutput(command)
    return {
      status: raw.startsWith('[!]') ? 1 : 0,
      output: stripAnsi(raw),
      durationMs: Math.round(performance.now() - started),
    }
  }
  return invoke<CommandOutput>('plugin:proxmark3|execute', { command })
}

export async function executeStream(
  command: string,
  onChunk: (chunk: string) => void,
): Promise<CommandOutput> {
  if (!isTauri) {
    if (!mockSession.open) throw new Error('No Proxmark3 session is open')
    const started = performance.now()
    const raw = mockOutput(command)
    let collected = ''
    const chunks = mockChunks(raw)
    for (const [index, chunk] of chunks.entries()) {
      await delay(index === 0 ? 80 : 55)
      collected += chunk
      onChunk(chunk)
    }
    return {
      status: raw.startsWith('[!]') ? 1 : 0,
      output: stripAnsi(collected),
      durationMs: Math.round(performance.now() - started),
    }
  }

  const unlisten = await listen<OutputChunk>('proxmark3://output', (event) => {
    onChunk(event.payload.chunk)
  })
  try {
    return await invoke<CommandOutput>('plugin:proxmark3|execute_stream', { command })
  } finally {
    unlisten()
  }
}

export async function status(): Promise<SessionInfo> {
  if (!isTauri) return { ...mockSession }
  return invoke<SessionInfo>('plugin:proxmark3|status')
}

/** Sends bytes to the client's stdin while a streaming command is running. */
export async function sendInput(data: string): Promise<void> {
  if (!isTauri) return
  await invoke('plugin:proxmark3|input', { data })
}

export async function version(): Promise<string> {
  if (!isTauri) return MOCK_CLIENT_VERSION
  return invoke<string>('plugin:proxmark3|version')
}
