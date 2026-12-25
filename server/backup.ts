import { DatabaseSync } from 'node:sqlite'
import {
  accessSync, closeSync, constants, createWriteStream, fsyncSync, linkSync, mkdirSync,
  openSync, readFileSync, readSync, readdirSync, renameSync, rmSync, statSync, writeFileSync, writeSync
} from 'node:fs'
import { join, resolve, sep } from 'node:path'
import { randomUUID } from 'node:crypto'
import { pipeline } from 'node:stream/promises'
import type { Readable } from 'node:stream'
import { isMainThread, parentPort, Worker, workerData } from 'node:worker_threads'
import type { BackupStatus } from '../shared/types.ts'
import { stripCredentials } from './schema.ts'

export const defaultBackupTime = '03:10'
export const defaultBackupRetentionDays = 7
const snapshotFilePattern = /^\d{4}-\d\d-\d\d\.sqlite$/
const statusFileName = 'backup-status.json'

export type BackupConfig = {
  backupDir?: string
  schedule: string | null
  retentionDays: number
}

export type SnapshotOptions = {
  now?: number
  backupDir?: string
  retentionDays?: number
}

type StoredStatus = {
  lastAttemptAt: number | null
  lastSuccessAt: number | null
  lastFailureAt: number | null
  lastError: string | null
  lastSizeBytes: number | null
}

type WorkerRequest =
  | { kind: 'nurserylog-backup', dataDir: string, backupDir?: string, retentionDays: number, now?: number }
  | { kind: 'nurserylog-backup-download', dataDir: string, now?: number }

type WorkerResponse =
  | { ok: true, file: string | null }
  | { ok: false, error: string, code: string }

export class BackupError extends Error {
  code: string
  constructor(message: string, code = 'BACKUP_ERROR') {
    super(message)
    this.code = code
  }
}

export function parseBackupConfig(options: {
  dataDir?: string
  backupDir?: string
  backupTime?: string
  backupRetentionDays?: string | number
  publicRoot?: string
} = {}): BackupConfig {
  const rawDir = options.backupDir?.trim()
  let backupDir: string | undefined
  if (rawDir) {
    backupDir = resolve(rawDir)
    if (options.publicRoot) {
      const root = resolve(options.publicRoot)
      if (backupDir === root || backupDir.startsWith(root + sep)) {
        throw new Error('Keep BACKUP_DIR outside the public dist directory.')
      }
    }
    if (options.dataDir && backupDir === resolve(options.dataDir)) {
      throw new Error('Keep BACKUP_DIR separate from DATA_DIR.')
    }
  }

  const rawTime = options.backupTime?.trim()
  let schedule: string | null = defaultBackupTime
  if (rawTime) {
    if (rawTime.toLowerCase() === 'off') schedule = null
    else if (/^([01]\d|2[0-3]):([0-5]\d)$/.test(rawTime)) schedule = rawTime
    else throw new Error('BACKUP_TIME must be HH:MM (24-hour) or off.')
  }

  const rawDays = options.backupRetentionDays === undefined ? '' : String(options.backupRetentionDays).trim()
  let retentionDays = defaultBackupRetentionDays
  if (rawDays) {
    const parsed = Number(rawDays)
    if (!/^\d+$/.test(rawDays) || parsed < 1 || parsed > 365) {
      throw new Error('BACKUP_RETENTION_DAYS must be a whole number from 1 to 365.')
    }
    retentionDays = parsed
  }

  return { backupDir, schedule, retentionDays }
}

export function nextBackupAt(time: string, now = Date.now()) {
  const [hours, minutes] = time.split(':').map(Number)
  const next = new Date(now)
  next.setHours(hours!, minutes!, 0, 0)
  if (next.getTime() <= now) {
    next.setDate(next.getDate() + 1)
    next.setHours(hours!, minutes!, 0, 0)
  }
  return next.getTime()
}

export function sanitizeBackupError(error: unknown): string {
  if (error instanceof BackupError) return error.message
  const code = (error as NodeJS.ErrnoException)?.code
  if (code === 'ENOENT') return 'Backup destination was not found. Check that the disk or NAS is mounted.'
  if (code === 'ENOTDIR') return 'Backup destination is not a folder.'
  if (code === 'EACCES' || code === 'EPERM' || code === 'EROFS') return 'Backup destination is not writable. Check folder permissions.'
  if (code === 'ENOSPC') return 'Not enough free space to complete the backup.'
  if (code === 'EIO' || code === 'ESTALE' || code === 'ETIMEDOUT' || code === 'ENOTCONN' || code === 'EHOSTUNREACH') {
    return 'Backup destination disconnected during copy. Check the disk or NAS mount.'
  }
  return 'Backup failed. Check server logs and backup storage.'
}

function sanitize(file: string) {
  const copy = new DatabaseSync(file)
  try {
    if (!copy.prepare('SELECT id FROM household').get()) throw new BackupError('No family in this snapshot.', 'NO_HOUSEHOLD')
    stripCredentials(copy)
    if (copy.prepare('PRAGMA integrity_check').get()?.integrity_check !== 'ok') {
      throw new BackupError('Backup verification failed.', 'INTEGRITY_FAILED')
    }
  } finally { copy.close() }
}

function readStoredStatus(data: string): StoredStatus {
  const empty: StoredStatus = {
    lastAttemptAt: null,
    lastSuccessAt: null,
    lastFailureAt: null,
    lastError: null,
    lastSizeBytes: null,
  }
  try {
    const raw = JSON.parse(readFileSync(join(data, statusFileName), 'utf8'))
    if (!raw || typeof raw !== 'object') return empty
    const num = (v: unknown) => typeof v === 'number' && Number.isFinite(v) ? v : null
    return {
      lastAttemptAt: num(raw.lastAttemptAt),
      lastSuccessAt: num(raw.lastSuccessAt),
      lastFailureAt: num(raw.lastFailureAt),
      lastError: typeof raw.lastError === 'string' ? raw.lastError : null,
      lastSizeBytes: num(raw.lastSizeBytes),
    }
  } catch {
    return empty
  }
}

function writeStoredStatus(data: string, status: StoredStatus) {
  const temp = join(data, `.${statusFileName}.${randomUUID()}.tmp`)
  try {
    writeFileSync(temp, JSON.stringify(status) + '\n', { mode: 0o600 })
    renameSync(temp, join(data, statusFileName))
  } catch {
    // Status tracking must never mask a completed backup or primary error.
  } finally {
    rmSync(temp, { force: true })
  }
}

function inspectDestination(data: string, backupDir?: string) {
  const configured = !!backupDir
  const destDir = backupDir ?? join(data, 'backups')
  let separateDevice = false
  let destinationReady = !configured
  let snapshotCount = 0
  try {
    const destStat = statSync(destDir)
    if (!destStat.isDirectory()) return { configured, separateDevice: false, destinationReady: false, snapshotCount: 0 }
    try {
      separateDevice = statSync(data).dev !== destStat.dev
    } catch {
      separateDevice = false
    }
    try {
      accessSync(destDir, constants.R_OK | constants.W_OK | constants.X_OK)
      destinationReady = true
    } catch {
      destinationReady = false
    }
    try {
      snapshotCount = readdirSync(destDir).filter(name => snapshotFilePattern.test(name)).length
    } catch {
      snapshotCount = 0
    }
  } catch {
    if (configured) destinationReady = false
  }
  return { configured, separateDevice, destinationReady, snapshotCount }
}

export function readBackupStatus(data: string, config: BackupConfig, running = false): BackupStatus {
  const stored = readStoredStatus(data)
  const dest = inspectDestination(data, config.backupDir)
  return {
    ...dest,
    schedule: config.schedule,
    retentionDays: config.retentionDays,
    running,
    ...stored,
  }
}

function createVerifiedCopy(data: string, destination: string): boolean {
  const db = new DatabaseSync(join(data, 'nurserylog.sqlite'), { readOnly: true })
  try {
    db.exec('PRAGMA busy_timeout = 5000')
    if (!db.prepare('SELECT id FROM household').get()) return false
    db.prepare('VACUUM INTO ?').run(destination)
  } finally {
    db.close()
  }
  sanitize(destination)
  return true
}

function fsyncFile(file: string) {
  const fd = openSync(file, 'r')
  try {
    fsyncSync(fd)
  } catch (error) {
    const code = (error as NodeJS.ErrnoException)?.code
    if (code !== 'EINVAL' && code !== 'ENOTSUP') throw error
  } finally {
    closeSync(fd)
  }
}

function publishToDestination(staging: string, destDir: string, filename: string, preferCopy: boolean) {
  const target = join(destDir, filename)
  if (!preferCopy) {
    try {
      fsyncFile(staging)
      renameSync(staging, target)
      return target
    } catch (error) {
      if ((error as NodeJS.ErrnoException)?.code !== 'EXDEV') throw error
    }
  }
  const destTemp = join(destDir, `.backup-${randomUUID()}.tmp`)
  const buffer = Buffer.allocUnsafe(1024 * 1024)
  let srcFd: number | undefined
  let dstFd: number | undefined
  try {
    srcFd = openSync(staging, 'r')
    dstFd = openSync(destTemp, 'wx', 0o600)
    while (true) {
      const bytes = readSync(srcFd, buffer, 0, buffer.length, null)
      if (!bytes) break
      let offset = 0
      while (offset < bytes) {
        offset += writeSync(dstFd, buffer, offset, bytes - offset)
      }
    }
    try {
      fsyncSync(dstFd)
    } catch (error) {
      const code = (error as NodeJS.ErrnoException)?.code
      if (code !== 'EINVAL' && code !== 'ENOTSUP') throw error
    }
    closeSync(dstFd)
    dstFd = undefined
    closeSync(srcFd)
    srcFd = undefined
    renameSync(destTemp, target)
    return target
  } finally {
    if (dstFd !== undefined) closeSync(dstFd)
    if (srcFd !== undefined) closeSync(srcFd)
    rmSync(destTemp, { force: true })
  }
}

export function createDownloadSnapshot(data: string): string | undefined {
  const staging = join(data, `.download-${randomUUID()}.tmp`)
  try {
    if (!createVerifiedCopy(data, staging)) return undefined
    return staging
  } catch (error) {
    rmSync(staging, { force: true })
    throw error
  }
}

function assertDestinationDir(destDir: string) {
  let info
  try {
    info = statSync(destDir)
  } catch (error) {
    const code = (error as NodeJS.ErrnoException)?.code
    if (code === 'ENOENT') throw new BackupError('Backup destination was not found. Check that the disk or NAS is mounted.', 'ENOENT')
    throw error
  }
  if (!info.isDirectory()) throw new BackupError('Backup destination is not a folder.', 'ENOTDIR')
}

export function snapshot(data: string, nowOrOptions: number | SnapshotOptions = Date.now()) {
  const options: SnapshotOptions = typeof nowOrOptions === 'number' ? { now: nowOrOptions } : nowOrOptions
  const now = options.now ?? Date.now()
  const retentionDays = options.retentionDays ?? defaultBackupRetentionDays
  const customDir = options.backupDir?.trim() ? resolve(options.backupDir.trim()) : undefined
  const destDir = customDir ?? join(data, 'backups')
  const staging = join(data, `.backup-${randomUUID()}.tmp`)

  if (!customDir) mkdirSync(destDir, { mode: 0o700, recursive: true })

  let hasHousehold = false
  try {
    const db = new DatabaseSync(join(data, 'nurserylog.sqlite'), { readOnly: true })
    try {
      db.exec('PRAGMA busy_timeout = 5000')
      hasHousehold = !!db.prepare('SELECT id FROM household').get()
      if (!hasHousehold) return undefined
      if (customDir) assertDestinationDir(destDir)
      db.prepare('VACUUM INTO ?').run(staging)
    } finally {
      db.close()
    }
    sanitize(staging)

    const date = new Date(now).toISOString().slice(0, 10)
    const file = publishToDestination(staging, destDir, `${date}.sqlite`, !!customDir)

    const cutoff = new Date(now - (retentionDays - 1) * 86400_000).toISOString().slice(0, 10)
    for (const name of readdirSync(destDir)) {
      if (snapshotFilePattern.test(name) && name.slice(0, 10) < cutoff) {
        rmSync(join(destDir, name))
      }
    }

    const size = statSync(file).size
    const previous = readStoredStatus(data)
    writeStoredStatus(data, {
      ...previous,
      lastAttemptAt: now,
      lastSuccessAt: now,
      lastError: null,
      lastSizeBytes: size,
    })
    return file
  } catch (error) {
    if (hasHousehold) {
      const previous = readStoredStatus(data)
      writeStoredStatus(data, {
        ...previous,
        lastAttemptAt: now,
        lastFailureAt: now,
        lastError: sanitizeBackupError(error),
      })
    }
    throw error
  } finally {
    rmSync(staging, { force: true })
  }
}

export async function restore(data: string, input: Readable) {
  mkdirSync(data, { mode: 0o700, recursive: true })
  if (readdirSync(data).length) throw new Error('Restore requires a new, empty data directory.')
  const temp = join(data, randomUUID() + '.tmp')
  try {
    await pipeline(input, createWriteStream(temp, { flags: 'wx', mode: 0o600 }))
    sanitize(temp)
    // Publish atomically, without replacing a journal created in the meantime.
    linkSync(temp, join(data, 'nurserylog.sqlite'))
  } finally {
    rmSync(temp, { force: true })
  }
}

const workerUrl = new URL('./backup.ts', import.meta.url)

function runWorker(request: WorkerRequest, workers: Set<Worker>): Promise<string | null> {
  return new Promise((resolvePromise, rejectPromise) => {
    const worker = new Worker(workerUrl, { workerData: request, execArgv: [] })
    workers.add(worker)
    let settled = false
    const finish = (fn: () => void) => {
      if (settled) return
      settled = true
      workers.delete(worker)
      fn()
    }
    worker.once('message', (msg: WorkerResponse) => {
      finish(() => {
        if (msg.ok) resolvePromise(msg.file)
        else rejectPromise(new BackupError(msg.error, msg.code))
      })
    })
    worker.once('error', error => {
      finish(() => rejectPromise(new BackupError(sanitizeBackupError(error), (error as NodeJS.ErrnoException)?.code ?? 'WORKER_ERROR')))
    })
    worker.once('exit', code => {
      finish(() => rejectPromise(new BackupError(
        code === 0 ? 'Backup stopped before finishing.' : 'Backup failed. Check server logs and backup storage.',
        'WORKER_EXIT'
      )))
    })
  })
}

export function createBackupManager(dataDir: string, config: BackupConfig) {
  const workers = new Set<Worker>()
  let running = false
  let closed = false
  let timer: ReturnType<typeof setTimeout> | undefined

  if (config.backupDir) {
    const dest = inspectDestination(dataDir, config.backupDir)
    if (!dest.destinationReady) {
      console.warn('NurseryLog backup warning: BACKUP_DIR is not currently mounted or writable.')
    } else if (!dest.separateDevice) {
      console.warn('NurseryLog backup notice: BACKUP_DIR is on the same disk as DATA_DIR.')
    }
  }

  async function runSnapshot() {
    if (closed) throw new BackupError('Server is shutting down.', 'CLOSED')
    if (running) throw new BackupError('A backup is already running.', 'BUSY')
    running = true
    try {
      return await runWorker({
        kind: 'nurserylog-backup',
        dataDir,
        backupDir: config.backupDir,
        retentionDays: config.retentionDays,
      }, workers)
    } finally {
      running = false
    }
  }

  function scheduleNext(after = Date.now()) {
    if (closed || !config.schedule) return
    const target = nextBackupAt(config.schedule, after)
    const delay = Math.max(1000, target - Date.now())
    timer = setTimeout(async () => {
      timer = undefined
      if (closed) return
      if (!running) {
        try {
          const file = await runSnapshot()
          if (file) console.log('NurseryLog nightly backup completed.')
        } catch (error) {
          console.error('NurseryLog nightly backup failed:', (error as BackupError)?.code ?? 'unknown')
        }
      }
      scheduleNext(Math.max(Date.now(), target + 1000))
    }, delay)
    timer.unref()
  }

  scheduleNext()

  return {
    status(): BackupStatus {
      return readBackupStatus(dataDir, config, running)
    },
    async runNow(): Promise<BackupStatus> {
      await runSnapshot()
      return readBackupStatus(dataDir, config, running)
    },
    async createDownload(): Promise<string> {
      if (closed) throw new BackupError('Server is shutting down.', 'CLOSED')
      const file = await runWorker({ kind: 'nurserylog-backup-download', dataDir }, workers)
      if (!file) throw new BackupError('No family journal to back up yet.', 'NO_HOUSEHOLD')
      return file
    },
    close() {
      closed = true
      if (timer) clearTimeout(timer)
      timer = undefined
      for (const worker of workers) void worker.terminate()
      workers.clear()
    },
  }
}

if (!isMainThread && parentPort && workerData && typeof workerData === 'object') {
  const req = workerData as WorkerRequest
  try {
    if (req.kind === 'nurserylog-backup') {
      const file = snapshot(req.dataDir, {
        backupDir: req.backupDir,
        retentionDays: req.retentionDays,
        now: req.now,
      })
      parentPort.postMessage({ ok: true, file: file ?? null } satisfies WorkerResponse)
    } else if (req.kind === 'nurserylog-backup-download') {
      const file = createDownloadSnapshot(req.dataDir)
      parentPort.postMessage({ ok: true, file: file ?? null } satisfies WorkerResponse)
    }
  } catch (error) {
    parentPort.postMessage({
      ok: false,
      error: sanitizeBackupError(error),
      code: (error as NodeJS.ErrnoException)?.code ?? 'unknown',
    } satisfies WorkerResponse)
  }
} else if (import.meta.main) {
  process.umask(0o077)
  const dir = resolve(process.env.DATA_DIR || 'data')
  if (process.argv[2] === 'restore') {
    await restore(dir, process.stdin)
  } else {
    const config = parseBackupConfig({
      dataDir: dir,
      backupDir: process.env.BACKUP_DIR,
      backupTime: process.env.BACKUP_TIME,
      backupRetentionDays: process.env.BACKUP_RETENTION_DAYS,
    })
    const file = snapshot(dir, {
      backupDir: config.backupDir,
      retentionDays: config.retentionDays,
    })
    if (file) console.log(file)
  }
}
