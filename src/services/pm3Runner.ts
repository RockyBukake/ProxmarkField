import { readonly, ref } from 'vue'
import { execute, executeStream, sendInput, type CommandOutput } from '@/services/pm3'
import { stripAnsi } from '@/utils/ansi'

export interface CommandTranscript {
  id: string
  command: string
  output: string
  status: number
  durationMs: number
  timestamp: number
}

export interface ActiveStreamState {
  command: string
  startedAt: number
  output: string
}

const MAX_TRANSCRIPTS = 25

const _isBusy = ref(false)
const _activeStream = ref<ActiveStreamState | null>(null)
const _recentTranscripts = ref<CommandTranscript[]>([])

export const isBusy = readonly(_isBusy)
export const activeStream = readonly(_activeStream)
export const recentTranscripts = readonly(_recentTranscripts)

let mutexQueue: Promise<void> = Promise.resolve()
let activeCount = 0
let transcriptSeq = 0

function recordTranscript(command: string, result: CommandOutput, timestamp: number): void {
  transcriptSeq += 1
  const entry: CommandTranscript = {
    id: `${timestamp}-${transcriptSeq}`,
    command,
    output: result.output,
    status: result.status,
    durationMs: result.durationMs,
    timestamp,
  }
  _recentTranscripts.value = [entry, ..._recentTranscripts.value].slice(0, MAX_TRANSCRIPTS)
}

function enqueue<T>(fn: () => Promise<T>): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    const task = async () => {
      try {
        resolve(await fn())
      } catch (err) {
        reject(err)
      }
    }
    mutexQueue = mutexQueue.then(task, task)
  })
}

/**
 * Executes a single Proxmark3 command serialized behind the runner mutex.
 * If `timeoutMs > 0`, rejects on timeout while still waiting for the underlying
 * execution to settle before releasing the mutex so `PM3_LOCK` cannot collide.
 */
export function runCommand(command: string, timeoutMs = 60000): Promise<CommandOutput> {
  return new Promise<CommandOutput>((resolve, reject) => {
    const task = async () => {
      activeCount += 1
      _isBusy.value = true
      const startedAt = Date.now()
      let timer: ReturnType<typeof setTimeout> | undefined
      let timedOut = false
      const execPromise = execute(command)

      try {
        let result: CommandOutput
        if (timeoutMs > 0) {
          result = await new Promise<CommandOutput>((res, rej) => {
            timer = setTimeout(() => {
              timedOut = true
              rej(new Error(`Command timed out after ${timeoutMs}ms: ${command}`))
            }, timeoutMs)

            execPromise.then(
              (out) => {
                if (timer) clearTimeout(timer)
                res(out)
              },
              (err) => {
                if (timer) clearTimeout(timer)
                rej(err)
              },
            )
          })
        } else {
          result = await execPromise
        }

        recordTranscript(command, result, startedAt)
        resolve(result)
      } catch (err) {
        if (timedOut) {
          reject(err)
          // Drain underlying command before releasing mutex so PM3_LOCK stays serialized.
          await execPromise.then(
            (out) => {
              recordTranscript(command, out, startedAt)
            },
            () => {
              // Underlying command failed after timeout already reported to caller.
            },
          )
        } else {
          const message = err instanceof Error ? err.message : String(err)
          recordTranscript(
            command,
            { status: -1, output: message, durationMs: Date.now() - startedAt },
            startedAt,
          )
          reject(err)
        }
      } finally {
        if (timer) clearTimeout(timer)
        activeCount -= 1
        _isBusy.value = activeCount > 0
      }
    }

    mutexQueue = mutexQueue.then(task, task)
  })
}

/**
 * Executes a streaming Proxmark3 command serialized behind the runner mutex,
 * tracking live output in `activeStream` and forwarding chunks to `onChunk`.
 */
export function runStream(
  command: string,
  onChunk?: (chunk: string) => void,
): Promise<CommandOutput> {
  return enqueue(async () => {
    activeCount += 1
    _isBusy.value = true
    const startedAt = Date.now()
    _activeStream.value = { command, startedAt, output: '' }

    try {
      const result = await executeStream(command, (chunk) => {
        const cleanChunk = stripAnsi(chunk)
        if (_activeStream.value) {
          _activeStream.value = {
            ..._activeStream.value,
            output: _activeStream.value.output + cleanChunk,
          }
        }
        onChunk?.(chunk)
      })
      recordTranscript(command, result, startedAt)
      return result
    } catch (err) {
      const message = err instanceof Error ? err.message : String(err)
      recordTranscript(
        command,
        { status: -1, output: message, durationMs: Date.now() - startedAt },
        startedAt,
      )
      throw err
    } finally {
      _activeStream.value = null
      activeCount -= 1
      _isBusy.value = activeCount > 0
    }
  })
}

/** Sends a newline to stdin to interrupt an active streaming command if one is running. */
export async function stopActive(): Promise<void> {
  if (_activeStream.value !== null) {
    await sendInput('\n')
  }
}

export function usePm3Runner() {
  return {
    isBusy,
    activeStream,
    recentTranscripts,
    runCommand,
    runStream,
    stopActive,
  }
}
