import assert from 'node:assert/strict'
import { test } from 'node:test'
import type { FeedEntry, State } from '../shared/types.ts'
import { createSession, type EventStream } from '../src/session.ts'

function sampleState(revision: number, entries: State['entries'] = []): State {
  const me = { id: 'm1', name: 'Sam', owner: true }
  return {
    baby: { name: 'Riley', birthDate: '2026-01-01', units: 'metric' },
    newborn: { enabled: false, from: 'start', minutes: 120 },
    pushEnabled: false,
    me,
    members: [me],
    entries,
    revision,
  }
}

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

class FakeStream implements EventStream {
  private messageHandler?: (data: string) => void
  private errorHandler?: () => void
  open = true
  closed = false
  onMessage(handler: (data: string) => void) { this.messageHandler = handler }
  onError(handler: () => void) { this.errorHandler = handler }
  isOpen() { return this.open }
  emitMessage(data: string) { this.messageHandler?.(data) }
  emitError() { this.errorHandler?.() }
  close() {
    this.closed = true
    this.open = false
  }
}

test('live session boots, ignores stale revisions, refreshes on SSE updates, and handles 401 expiry', async () => {
  const streams: FakeStream[] = []
  const resets: string[] = []
  let currentRevision = 2
  let rejectWith401 = false
  let lifecycle: { onResume: () => void, onOffline: () => void } | undefined

  const session = createSession({
    fetch: async (input) => {
      const url = String(input)
      if (url === '/api/status') return jsonResponse({ setup: false })
      if (rejectWith401) return jsonResponse({ error: 'Expired' }, 401)
      if (url === '/api/obb/state') return jsonResponse(sampleState(currentRevision))
      return jsonResponse({ ok: true })
    },
    createStream: () => {
      const stream = new FakeStream()
      streams.push(stream)
      return stream
    },
    onLifecycle: handlers => {
      lifecycle = handlers
      return () => { lifecycle = undefined }
    },
    onReset: reason => resets.push(reason),
    setInterval: (() => 1) as unknown as typeof setInterval,
    clearInterval: () => {},
  })

  assert.equal(await session.boot(), 'live')
  assert.equal(session.getSnapshot().phase, 'live')
  assert.equal(session.getSnapshot().connected, true)
  assert.equal(session.getSnapshot().state?.revision, 2)
  assert.equal(streams.length, 1)

  // A stale revision from a slow response must never regress state.
  currentRevision = 1
  await session.refresh()
  assert.equal(session.getSnapshot().state?.revision, 2)

  // An SSE message with a newer revision triggers a refresh.
  currentRevision = 3
  streams[0].emitMessage('3')
  await new Promise(resolve => setTimeout(resolve, 10))
  assert.equal(session.getSnapshot().state?.revision, 3)

  // Offline marks disconnected; resume refreshes back to connected.
  lifecycle?.onOffline()
  assert.equal(session.getSnapshot().connected, false)
  lifecycle?.onResume()
  await new Promise(resolve => setTimeout(resolve, 10))
  assert.equal(session.getSnapshot().connected, true)

  // A 401 during an active session clears state, closes the stream, and returns to welcome.
  rejectWith401 = true
  await assert.rejects(() => session.request('invites', 'POST', { device: true }))
  assert.equal(session.getSnapshot().phase, 'welcome')
  assert.equal(session.getSnapshot().state, undefined)
  assert.equal(streams[0].closed, true)
  assert.deepEqual(resets, ['expired'])

  session.dispose()
})

test('demo session shares newborn schedule backfill, active-timer uniqueness, and photo lifecycle', async () => {
  const now = Date.UTC(2026, 2, 10, 12, 0)
  const session = createSession({ now: () => now })
  session.startDemo(now)
  assert.equal(session.getSnapshot().phase, 'demo')

  // Enforce single active timer per kind in demo mode just like the server.
  await session.saveEntry({ id: 's1', kind: 'sleep', start: now - 60_000, running: true })
  await assert.rejects(
    () => session.saveEntry({ id: 's2', kind: 'sleep', start: now, running: true }),
    /already running/,
  )

  // Photo URL is scoped inside the demo adapter and cleared on delete.
  const photo = 'data:image/jpeg;base64,abc'
  await session.saveEntry({ id: 'n1', kind: 'note', start: now, note: 'Smile', photo })
  const note = session.getSnapshot().state!.entries.find(e => e.id === 'n1')!
  assert.equal(note.hasPhoto, true)
  assert.equal(session.photoUrl(note), photo)
  await session.saveEntry({ id: 'n1', kind: 'note', start: now, note: 'Smile' }, note, true)
  assert.equal(session.photoUrl(note), '')

  // Newborn mode backfills prior feed so deleting the newer feed restores the pre-newborn deadline.
  await session.setNewborn(true)
  const original = session.getSnapshot().state!.newborn
  assert.equal(original.enabled, true)
  await session.saveEntry({
    id: 'f-new', kind: 'feed', method: 'bottle', amountMl: 90, start: now + 1000,
    nextFeed: { from: 'end', minutes: 45 },
  })
  assert.deepEqual(session.getSnapshot().state!.newborn, { enabled: true, from: 'end', minutes: 45 })
  const created = session.getSnapshot().state!.entries.find((e): e is FeedEntry => e.id === 'f-new')!
  await session.saveEntry({ ...created }, created, true)
  assert.deepEqual(session.getSnapshot().state!.newborn, original)

  session.dispose()
})
