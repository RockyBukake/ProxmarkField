import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { CommandOutput } from '@/services/pm3'

const { mockExecute, mockExecuteStream, mockSendInput } = vi.hoisted(() => ({
  mockExecute: vi.fn<(command: string) => Promise<CommandOutput>>(),
  mockExecuteStream: vi.fn<
    (command: string, onChunk: (chunk: string) => void) => Promise<CommandOutput>
  >(),
  mockSendInput: vi.fn<(data: string) => Promise<void>>(),
}))

vi.mock('@/services/pm3', () => ({
  execute: mockExecute,
  executeStream: mockExecuteStream,
  sendInput: mockSendInput,
}))

import {
  activeStream,
  isBusy,
  recentTranscripts,
  runCommand,
  runStream,
  stopActive,
  usePm3Runner,
} from '@/services/pm3Runner'

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason?: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const flush = () => new Promise<void>((resolve) => setTimeout(resolve, 0))

describe('pm3Runner', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('exposes reactive runner state via usePm3Runner()', () => {
    const runner = usePm3Runner()
    expect(runner.isBusy.value).toBe(false)
    expect(runner.activeStream.value).toBeNull()
    expect(Array.isArray(runner.recentTranscripts.value)).toBe(true)
  })

  it('serializes 3 simultaneous commands in strict FIFO order', async () => {
    const events: string[] = []
    const d1 = deferred<CommandOutput>()
    const d2 = deferred<CommandOutput>()
    const d3 = deferred<CommandOutput>()

    mockExecute.mockImplementation((cmd) => {
      events.push(`start:${cmd}`)
      if (cmd === 'cmd1') return d1.promise
      if (cmd === 'cmd2') return d2.promise
      return d3.promise
    })

    const p1 = runCommand('cmd1')
    const p2 = runCommand('cmd2')
    const p3 = runCommand('cmd3')

    try {
      await flush()
      expect(events).toEqual(['start:cmd1'])
      expect(isBusy.value).toBe(true)

      d1.resolve({ status: 0, output: 'out1', durationMs: 10 })
      const r1 = await p1
      expect(r1.output).toBe('out1')
      await flush()
      expect(events).toEqual(['start:cmd1', 'start:cmd2'])

      d2.resolve({ status: 0, output: 'out2', durationMs: 12 })
      const r2 = await p2
      expect(r2.output).toBe('out2')
      await flush()
      expect(events).toEqual(['start:cmd1', 'start:cmd2', 'start:cmd3'])

      d3.resolve({ status: 0, output: 'out3', durationMs: 14 })
      const r3 = await p3
      expect(r3.output).toBe('out3')
      await flush()
      expect(isBusy.value).toBe(false)
    } finally {
      d1.resolve({ status: 0, output: 'cleanup', durationMs: 0 })
      d2.resolve({ status: 0, output: 'cleanup', durationMs: 0 })
      d3.resolve({ status: 0, output: 'cleanup', durationMs: 0 })
      await Promise.allSettled([p1, p2, p3])
    }
  })

  it('rejects on timeout while keeping the mutex locked until underlying execute settles', async () => {
    const d1 = deferred<CommandOutput>()
    const d2 = deferred<CommandOutput>()
    const started: string[] = []

    mockExecute.mockImplementation((cmd) => {
      started.push(cmd)
      return cmd === 'slow' ? d1.promise : d2.promise
    })

    const slowPromise = runCommand('slow', 30)
    const nextPromise = runCommand('next')

    try {
      await expect(slowPromise).rejects.toThrow(/timed out/i)
      // Underlying slow execute has not settled yet, so 'next' must still wait for PM3_LOCK safety
      expect(started).toEqual(['slow'])
      expect(isBusy.value).toBe(true)

      d1.resolve({ status: 0, output: 'late', durationMs: 50 })
      await new Promise((r) => setTimeout(r, 15))
      expect(started).toEqual(['slow', 'next'])

      d2.resolve({ status: 0, output: 'ok', durationMs: 5 })
      await expect(nextPromise).resolves.toMatchObject({ output: 'ok' })
      expect(isBusy.value).toBe(false)
    } finally {
      d1.resolve({ status: 0, output: 'cleanup', durationMs: 0 })
      d2.resolve({ status: 0, output: 'cleanup', durationMs: 0 })
      await Promise.allSettled([slowPromise, nextPromise])
    }
  })

  it('streams chunks into activeStream, strips ANSI in activeStream, and stops via sendInput("\\n")', async () => {
    const dStream = deferred<CommandOutput>()
    const receivedChunks: string[] = []

    mockExecuteStream.mockImplementation(async (_cmd, onChunk) => {
      onChunk('\x1b[32m[+] line1\x1b[0m\n')
      onChunk('[=] line2\n')
      return dStream.promise
    })
    mockSendInput.mockResolvedValue(undefined)

    const streamPromise = runStream('hf mf autopwn', (chunk) => receivedChunks.push(chunk))
    try {
      await flush()

      expect(isBusy.value).toBe(true)
      expect(activeStream.value?.command).toBe('hf mf autopwn')
      expect(activeStream.value?.output).toBe('[+] line1\n[=] line2\n')
      expect(receivedChunks).toEqual(['\x1b[32m[+] line1\x1b[0m\n', '[=] line2\n'])

      await stopActive()
      expect(mockSendInput).toHaveBeenCalledWith('\n')

      dStream.resolve({ status: 0, output: '[+] line1\n[=] line2\n', durationMs: 25 })
      await streamPromise

      expect(activeStream.value).toBeNull()
      expect(isBusy.value).toBe(false)

      // Calling stopActive when nothing is streaming should not send input
      mockSendInput.mockClear()
      await stopActive()
      expect(mockSendInput).not.toHaveBeenCalled()
    } finally {
      dStream.resolve({ status: 0, output: 'cleanup', durationMs: 0 })
      await Promise.allSettled([streamPromise])
    }
  })

  it('caps recentTranscripts at 25 newest-first entries', async () => {
    mockExecute.mockImplementation(async (cmd) => ({
      status: 0,
      output: `out:${cmd}`,
      durationMs: 1,
    }))

    for (let i = 1; i <= 30; i++) {
      await runCommand(`cmd-${i}`)
    }

    expect(recentTranscripts.value).toHaveLength(25)
    expect(recentTranscripts.value[0].command).toBe('cmd-30')
    expect(recentTranscripts.value[24].command).toBe('cmd-6')
  })
})
