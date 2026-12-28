// A disposable family server for native development and end-to-end tests.
// It runs the production server code on loopback with a temporary journal.
//   node scripts/native/test-server.ts [--port 9190] [--control 9191] [--scenario family]
//
// App address:     http://127.0.0.1:9190   (Android: adb reverse tcp:9190 tcp:9190)
// Control address: http://127.0.0.1:9191   (Android: adb reverse tcp:9191 tcp:9191)
//   GET  /health                      {ok, scenario}
//   POST /scenario {name}             new | empty | family | newborn. Wipes the journal. Returns fresh codes.
//   POST /partner {entry}             Alex, the other caregiver, logs or edits an entry. id and start default.
//   POST /partner/finish {kind}       Alex finishes the running timer of that kind.
//   POST /revoke {name}               The owner removes the caregiver with that name.
//   POST /offline {offline}           Stops or restarts the app server without losing the journal.
//   POST /lose-reply                  The next entry write is stored, but its answer never arrives.
//   GET  /state                       The journal as the owner sees it, for assertions.
// The new scenario has no owner yet, so /state, /partner and /revoke need POST /adopt {code}
// first, with a device code created in the app.
import { once } from 'node:events'
import { mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { createServer, type Server } from 'node:http'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { parseArgs } from 'node:util'
import { createApp } from '../../server/index.ts'
import { dateKey } from '../../shared/format.ts'
import { localDay } from '../../shared/analytics.ts'
import { pairingLink } from '../../shared/pairing.ts'
import type { Entry, EntryInput, State } from '../../shared/types.ts'
import { demoState } from '../../src/demo.ts'

const { values: options } = parseArgs({ options: {
  port: { type: 'string', default: '9190' }, control: { type: 'string', default: '9191' }, scenario: { type: 'string', default: 'family' },
} })
const host = '127.0.0.1'
const origin = `http://${host}:${options.port}`
const scenarios = ['new', 'empty', 'family', 'newborn'] as const
type Scenario = typeof scenarios[number]

let app: Server | undefined
let dir = ''
let scenario: Scenario = 'new'
let owner = ''
let partner = ''

async function request<T = Record<string, unknown>>(path: string, cookie = '', method = 'GET', body?: unknown): Promise<{ data: T, cookie: string }> {
  const response = await fetch(origin + '/api/nl/' + path, {
    // Switching scenarios replaces the server on this port, so a pooled connection would be dead.
    method, headers: { Origin: origin, Connection: 'close', 'Content-Type': 'application/json', ...(cookie ? { Cookie: cookie } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const data = await response.json() as T & { error?: string }
  if (!response.ok) throw new Error(`${method} ${path}: ${response.status} ${data.error}`)
  return { data, cookie: response.headers.get('set-cookie')?.split(';')[0] ?? cookie }
}

let losesReply = false
async function start() {
  app = createApp({ dataDir: dir, pushTransport: async () => 201, backupTime: 'off' })
  app.prependListener('request', (req, res) => {
    if (!losesReply || req.method === 'GET' || !req.url?.startsWith('/api/nl/entries')) return
    losesReply = false
    res.end = () => { req.socket.destroy(); return res }
  })
  app.listen(Number(options.port), host)
  try { await once(app, 'listening') } catch (error) { app.close(); app = undefined; throw error }
}
async function stop() {
  if (!app) return
  const closed = once(app, 'close')
  app.close()
  app.closeAllConnections()
  await closed
  app = undefined
}

async function invite(device: boolean, cookie = owner) {
  const { data } = await request<{ code: string }>('invites', cookie, 'POST', { device })
  return { code: data.code, link: pairingLink(origin, { kind: device ? 'device' : 'caregiver', code: data.code }) }
}

async function load(name: Scenario) {
  await stop()
  if (dir) rmSync(dir, { recursive: true, force: true })
  dir = mkdtempSync(join(tmpdir(), 'nurserylog-native-'))
  scenario = name
  owner = partner = ''
  losesReply = false
  await start()
  const code = readFileSync(join(dir, 'setup-code'), 'utf8').trim()
  if (name === 'new') return { origin, setup: { code, link: pairingLink(origin, { kind: 'setup', code }) } }

  const now = Date.now()
  owner = (await request('setup', '', 'POST', { code, name: 'Sam', baby: { name: 'Riley', birthDate: dateKey(localDay(now, -37)), units: 'us' } })).cookie
  partner = (await request('join', '', 'POST', { code: (await invite(false)).code, name: 'Alex' })).cookie
  if (name !== 'empty') {
    const entries = demoState(now).entries.map(({ author: _a, updatedBy: _u, version: _v, hasPhoto: _h, ...entry }) => entry)
    await request('entries/import', owner, 'POST', { entries })
  }
  if (name === 'newborn') await request('newborn', owner, 'PUT', { enabled: true })
  // One code per role. "owner" signs in as Sam, "partner" as Alex and "caregiver" adds someone new.
  return { origin, owner: await invite(true), partner: await invite(true, partner), caregiver: await invite(false) }
}

async function state() {
  if (!owner) throw new Error('Set up the family in the app, then POST /adopt with a device code.')
  return (await request<State>('state', owner)).data
}
const routes: Record<string, (body: Record<string, unknown>) => Promise<unknown>> = {
  'GET /health': async () => ({ ok: true, scenario, origin }),
  'GET /state': state,
  'POST /scenario': async ({ name }) => {
    const next = scenarios.find(s => s === name)
    if (!next) throw new Error('Choose a scenario: ' + scenarios.join(', '))
    return load(next)
  },
  'POST /partner': async ({ entry }) => {
    const input = entry as Partial<EntryInput>
    const previous = (await state()).entries.find(e => e.id === input.id)
    if (previous) return (await request('entries/' + previous.id, partner, 'PUT', { ...previous, ...input, version: previous.version })).data
    return (await request('entries', partner, 'POST', { id: crypto.randomUUID(), start: Date.now(), ...input })).data
  },
  'POST /partner/finish': async ({ kind }) => {
    const running = (await state()).entries.find((e: Entry) => e.kind === kind && e.running)
    if (!running) throw new Error('No running timer')
    return (await request('entries/' + running.id, partner, 'PUT', { ...running, running: undefined, end: Math.max(Date.now(), running.start + 1) })).data
  },
  'POST /revoke': async ({ name }) => {
    const member = (await state()).members.find(m => m.name === name && !m.revoked)
    if (!member) throw new Error('No caregiver named ' + name)
    return (await request('members/' + member.id, owner, 'DELETE')).data
  },
  'POST /adopt': async ({ code }) => {
    owner = (await request('join', '', 'POST', { code })).cookie
    partner = (await request('join', '', 'POST', { code: (await invite(false)).code, name: 'Alex' })).cookie
    return { ok: true }
  },
  'POST /lose-reply': async () => { losesReply = true; return { ok: true } },
  'POST /offline': async ({ offline }) => {
    if (offline) await stop()
    else if (!app) await start()
    return { offline: !app }
  },
}

// One request at a time, so a scenario switch never overlaps another command.
let queue: Promise<unknown> = Promise.resolve()
const control = createServer(async (req, res) => {
  const chunks: Buffer[] = []
  for await (const chunk of req) chunks.push(chunk)
  const reply = (status: number, data: unknown) => {
    res.writeHead(status, { 'Content-Type': 'application/json' })
    res.end(JSON.stringify(data))
  }
  const route = routes[`${req.method} ${req.url}`]
  if (!route) return reply(404, { error: 'Unknown control route' })
  const run = queue.then(() => route(chunks.length ? JSON.parse(Buffer.concat(chunks).toString()) : {}))
  queue = run.catch(() => {})
  try { reply(200, await run) }
  catch (error) { reply(400, { error: error instanceof Error ? error.message : String(error) }) }
})

const first = scenarios.find(s => s === options.scenario)
if (!first) throw new Error('Choose a scenario: ' + scenarios.join(', '))

let closing: Promise<void> | undefined
function shutdown() {
  return closing ??= (async () => {
    control.close()
    control.closeAllConnections()
    await queue // A scenario switch in progress finishes before its journal is removed.
    await stop()
    if (dir) rmSync(dir, { recursive: true, force: true })
  })()
}
process.once('SIGTERM', shutdown)
process.once('SIGINT', shutdown)

try {
  // Claim both ports before creating a journal.
  control.listen(Number(options.control), host)
  await once(control, 'listening')
  const codes = await (queue = load(first))
  console.log(JSON.stringify({ ready: true, scenario, control: `http://${host}:${options.control}`, ...codes as object }))
} catch (error) {
  console.error(error instanceof Error ? error.message : error)
  process.exitCode = 1
  queue = Promise.resolve()
  await shutdown()
}
