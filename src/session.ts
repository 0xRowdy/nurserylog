import { isRunning, type Baby, type Entry, type EntryInput, type FeedEntry, type LogEntryInput, type NewbornMode, type State } from '../shared/types.ts'
import { effectiveNewborn, finalizeFeedSchedule, latestFeed, prepareFeedWrite } from '../shared/newborn.ts'
import { entryFingerprint } from '../shared/import.ts'
import { createApiClient, message, RequestError, type ApiRequest } from './api.ts'
import { demoState } from './demo.ts'

export type Phase = 'boot' | 'welcome' | 'live' | 'demo'

export type SessionSnapshot = {
  phase: Phase
  setup: boolean
  state?: State
  connected: boolean
  error: string
}

export type EventStream = {
  onMessage(handler: (data: string) => void): void
  onError(handler: () => void): void
  isOpen(): boolean
  close(): void
}

export type SessionEnv = {
  fetch?: typeof fetch
  createStream?: (url: string) => EventStream
  now?: () => number
  isOnline?: () => boolean
  onLifecycle?: (handlers: { onResume: () => void, onOffline: () => void }) => () => void
  onTick?: () => void
  onReset?: (reason: 'expired' | 'logout' | 'demo') => void
  demoOnly?: boolean
  setInterval?: typeof globalThis.setInterval
  clearInterval?: typeof globalThis.clearInterval
}

export type ImportResult = { imported: number, skipped: number }

const utf8 = new TextEncoder()
function batchEntries(entries: EntryInput[], maxCount = 2000, maxBytes = 6_000_000): EntryInput[][] {
  const batches: EntryInput[][] = []
  let current: EntryInput[] = []
  let bytes = 16
  for (const entry of entries) {
    const size = utf8.encode(JSON.stringify(entry)).byteLength + 1
    if (current.length && (current.length >= maxCount || bytes + size > maxBytes)) {
      batches.push(current)
      current = []
      bytes = 16
    }
    current.push(entry)
    bytes += size
  }
  if (current.length) batches.push(current)
  return batches
}

type Backend = {
  saveEntry(input: LogEntryInput, previous?: Entry, remove?: boolean): Promise<void>
  importEntries(entries: EntryInput[]): Promise<ImportResult>
  updateBaby(baby: Baby): Promise<void>
  setNewborn(enabled: boolean): Promise<void>
  revokeMember(id: string): Promise<void>
  logout(): Promise<void>
  photoUrl(entry: Entry): string
  refresh(): Promise<void>
  dispose(): void
}

function defaultLifecycle(handlers: { onResume: () => void, onOffline: () => void }) {
  if (typeof window === 'undefined' || typeof document === 'undefined') return () => {}
  const resume = () => { if (!document.hidden) handlers.onResume() }
  window.addEventListener('offline', handlers.onOffline)
  window.addEventListener('online', resume)
  window.addEventListener('pageshow', resume)
  document.addEventListener('visibilitychange', resume)
  return () => {
    window.removeEventListener('offline', handlers.onOffline)
    window.removeEventListener('online', resume)
    window.removeEventListener('pageshow', resume)
    document.removeEventListener('visibilitychange', resume)
  }
}

function defaultStream(url: string): EventStream {
  const source = new EventSource(url)
  return {
    onMessage(handler) { source.onmessage = event => handler(String(event.data)) },
    onError(handler) { source.onerror = () => handler() },
    isOpen: () => source.readyState === EventSource.OPEN,
    close: () => source.close(),
  }
}

export function createSession(env: SessionEnv = {}) {
  const now = env.now ?? Date.now
  const setTimer = env.setInterval ?? ((fn: () => void, ms: number) => globalThis.setInterval(fn, ms))
  const clearTimer = env.clearInterval ?? ((id: ReturnType<typeof globalThis.setInterval>) => globalThis.clearInterval(id))
  const isOnline = env.isOnline ?? (() => typeof navigator === 'undefined' ? true : navigator.onLine)
  const createStream = env.createStream ?? defaultStream
  const bindLifecycle = env.onLifecycle ?? defaultLifecycle

  const listeners = new Set<() => void>()
  let snapshot: SessionSnapshot = { phase: 'boot', setup: false, connected: false, error: '' }
  let generation = 0
  let revision = -1
  let backend: Backend | undefined

  function emit(patch: Partial<SessionSnapshot>) {
    snapshot = { ...snapshot, ...patch }
    for (const listener of listeners) listener()
  }

  function applyState(next: State) {
    if (next.revision < revision) return
    revision = next.revision
    emit({ state: next, error: '', connected: true })
  }

  function detach(nextPhase: Phase = 'boot') {
    generation++
    revision = -1
    backend?.dispose()
    backend = undefined
    emit({ phase: nextPhase, state: undefined, connected: false, error: '' })
  }

  function requestFor(at: number): ApiRequest {
    return createApiClient({
      fetch: env.fetch,
      onUnauthorized() {
        // Ignore a late 401 from a previous sign-in or while unauthenticated.
        if (at !== generation || snapshot.phase !== 'live') return
        detach('welcome')
        emit({ setup: false })
        env.onReset?.('expired')
      },
    })
  }

  const request: ApiRequest = (path, method = 'GET', body) => requestFor(generation)(path, method, body)

  function createLiveBackend(at: number): Backend {
    const api = requestFor(at)
    let stream: EventStream | undefined
    let fallback: ReturnType<typeof globalThis.setInterval> | undefined
    let unbindLifecycle: (() => void) | undefined

    async function refresh() {
      try {
        const next = await api<State>('state')
        if (generation === at) applyState(next)
      } catch (e) {
        if (generation !== at || snapshot.phase !== 'live') return
        emit({ connected: false, error: message(e) })
      }
    }

    const activeStream = createStream('/api/nl/stream')
    stream = activeStream
    activeStream.onMessage(data => {
      if (generation !== at) return
      if (Number(data) !== revision) void refresh()
      else emit({ connected: true, error: '' })
    })
    activeStream.onError(() => {
      if (generation !== at) return
      emit({ connected: false })
      void refresh()
    })
    const resume = () => {
      if (generation !== at) return
      env.onTick?.()
      void refresh()
    }
    unbindLifecycle = bindLifecycle({
      onResume: resume,
      onOffline: () => { if (generation === at) emit({ connected: false }) },
    })
    fallback = setTimer(() => {
      if (generation !== at) return
      if (!stream?.isOpen() || !isOnline()) resume()
    }, 20_000)

    return {
      async saveEntry(input, previous, remove) {
        if (remove) await api('entries/' + input.id, 'DELETE', { version: previous?.version })
        else if (previous) await api('entries/' + input.id, 'PUT', { ...input, version: previous.version })
        else await api('entries', 'POST', input)
        await refresh()
      },
      async importEntries(incoming) {
        let imported = 0
        let skipped = 0
        for (const batch of batchEntries(incoming)) {
          try {
            const res = await api<ImportResult>('entries/import', 'POST', { entries: batch })
            imported += res.imported
            skipped += res.skipped
          } catch (e) {
            if (e instanceof RequestError && e.status === 401) {
              if (imported > 0) {
                throw new RequestError(`Session expired after saving ${imported} of ${incoming.length} entries. Sign in again to import the rest.`, 401)
              }
              throw e
            }
            if (imported > 0) {
              await refresh()
              throw new Error(`Saved ${imported} of ${incoming.length} entries before an error occurred (${message(e)}). Retry to import the rest — saved entries will be skipped automatically.`)
            }
            throw e
          }
        }
        await refresh()
        return { imported, skipped }
      },
      async updateBaby(baby) {
        await api('baby', 'PUT', baby)
        await refresh()
      },
      async setNewborn(enabled) {
        await api('newborn', 'PUT', { enabled })
        await refresh()
      },
      async revokeMember(id) {
        await api('members/' + id, 'DELETE')
        await refresh()
      },
      async logout() {
        await api('logout', 'POST')
      },
      photoUrl(entry) {
        return '/api/nl/entries/' + entry.id + '/photo?v=' + entry.version
      },
      refresh,
      dispose() {
        stream?.close()
        stream = undefined
        if (fallback !== undefined) clearTimer(fallback)
        fallback = undefined
        unbindLifecycle?.()
        unbindLifecycle = undefined
      },
    }
  }

  function createDemoBackend(initial: State): Backend {
    const photos = new Map<string, string>()
    let storedNewborn: NewbornMode = { ...initial.newborn }
    let current: State = initial

    function commit(next: State) {
      current = next
      emit({ state: next, error: '' })
    }

    return {
      async saveEntry(input, previous, remove) {
        const { photo, newbornEnabled, ...raw } = input
        if (!remove && isRunning(input)) {
          const running = current.entries.find(e => e.kind === input.kind && e.id !== input.id && isRunning(e))
          if (running) throw new Error('This timer is already running.')
        }
        if (photo) photos.set(input.id, photo)
        if (photo === null || remove) photos.delete(input.id)
        const priorFeed = input.kind === 'feed' ? latestFeed(current.entries) : undefined
        let entries = current.entries.filter(e => e.id !== input.id)
        if (!remove) {
          let nextEntry = {
            ...raw,
            author: previous?.author ?? current.me.id,
            updatedBy: current.me.id,
            version: (previous?.version ?? 0) + 1,
            hasPhoto: photos.has(input.id),
          } as Entry
          if (nextEntry.kind === 'feed') {
            const prepared = prepareFeedWrite({
              entry: nextEntry,
              stored: storedNewborn,
              previous: previous?.kind === 'feed' ? previous : undefined,
              priorLatest: priorFeed,
              newbornEnabled,
            })
            nextEntry = prepared.entry
            if (prepared.settingsToSave) storedNewborn = prepared.settingsToSave
          }
          entries.push(nextEntry)
          entries.sort((a, b) => b.start - a.start)
          if (nextEntry.kind === 'feed') {
            const finalized = finalizeFeedSchedule({
              entry: nextEntry,
              stored: storedNewborn,
              priorLatest: priorFeed,
              isNewest: latestFeed(entries)?.id === nextEntry.id,
            })
            if (finalized.backfillPriorFeed) {
              const backfill: FeedEntry = finalized.backfillPriorFeed
              entries = entries.map(e => e.id === backfill.id ? backfill : e)
            }
            if (finalized.settingsToSave) storedNewborn = finalized.settingsToSave
          }
        }
        const newborn = effectiveNewborn(storedNewborn, latestFeed(entries))
        commit({ ...current, entries, newborn })
      },
      async importEntries(incoming) {
        const seen = new Set(current.entries.map(entryFingerprint))
        const added: Entry[] = []
        let imported = 0
        let skipped = 0
        for (const item of incoming) {
          const fp = entryFingerprint(item)
          if (seen.has(fp)) { skipped++; continue }
          seen.add(fp)
          added.push({ ...item, author: current.me.id, updatedBy: current.me.id, version: 1, hasPhoto: false } as Entry)
          imported++
        }
        const entries = [...current.entries, ...added].sort((a, b) => b.start - a.start)
        commit({ ...current, entries })
        return { imported, skipped }
      },
      async updateBaby(baby) {
        commit({ ...current, baby })
      },
      async setNewborn(enabled) {
        storedNewborn = { ...effectiveNewborn(storedNewborn, latestFeed(current.entries)), enabled }
        commit({ ...current, newborn: effectiveNewborn(storedNewborn, latestFeed(current.entries)) })
      },
      async revokeMember() {},
      async logout() {},
      photoUrl(entry) {
        return photos.get(entry.id) || ''
      },
      async refresh() {},
      dispose() {
        photos.clear()
      },
    }
  }

  function enterLive(next: State) {
    const at = generation
    backend?.dispose()
    revision = next.revision
    emit({ phase: 'live', state: next, connected: true, error: '' })
    backend = createLiveBackend(at)
  }

  async function boot(): Promise<Phase> {
    detach('boot')
    if (env.demoOnly) {
      emit({ setup: false, phase: 'welcome' })
      return 'welcome'
    }
    const at = generation
    const api = requestFor(at)
    try {
      const status = await api<{ setup: boolean }>('status')
      if (generation !== at) return snapshot.phase
      emit({ setup: status.setup })
      if (status.setup) {
        emit({ phase: 'welcome' })
        return 'welcome'
      }
      try {
        const next = await api<State>('state')
        if (generation !== at) return snapshot.phase
        enterLive(next)
        return 'live'
      } catch (e) {
        if (e instanceof RequestError && e.status === 401) {
          if (generation === at) emit({ phase: 'welcome' })
          return 'welcome'
        }
        throw e
      }
    } catch (e) {
      if (generation === at) emit({ error: message(e) })
      return 'boot'
    }
  }

  async function connect() {
    const at = ++generation
    revision = -1
    const next = await requestFor(at)<State>('state')
    if (generation !== at) return
    enterLive(next)
  }

  function startDemo(timestamp = now()) {
    detach('demo')
    const initial = demoState(timestamp)
    backend = createDemoBackend(initial)
    emit({ phase: 'demo', state: initial, error: '', connected: false })
    env.onReset?.('demo')
  }

  return {
    getSnapshot: () => snapshot,
    subscribe(listener: () => void) {
      listeners.add(listener)
      return () => { listeners.delete(listener) }
    },
    request,
    boot,
    connect,
    startDemo,
    refresh: () => backend?.refresh() ?? Promise.resolve(),
    saveEntry: (input: LogEntryInput, previous?: Entry, remove?: boolean) =>
      backend ? backend.saveEntry(input, previous, remove) : Promise.resolve(),
    importEntries: (entries: EntryInput[]): Promise<ImportResult> =>
      backend ? backend.importEntries(entries) : Promise.resolve({ imported: 0, skipped: 0 }),
    updateBaby: (baby: Baby) => backend ? backend.updateBaby(baby) : Promise.resolve(),
    setNewborn: (enabled: boolean) => backend ? backend.setNewborn(enabled) : Promise.resolve(),
    revokeMember: (id: string) => backend ? backend.revokeMember(id) : Promise.resolve(),
    photoUrl: (entry: Entry) => backend ? backend.photoUrl(entry) : '',
    async logout() {
      await backend?.logout()
      env.onReset?.('logout')
      await boot()
    },
    dispose() {
      detach('boot')
    },
  }
}

export type JournalSession = ReturnType<typeof createSession>
