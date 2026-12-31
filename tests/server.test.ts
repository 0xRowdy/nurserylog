import assert from 'node:assert/strict'
import { createDecipheriv, createECDH, hkdfSync, randomBytes, randomUUID } from 'node:crypto'
import { once } from 'node:events'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, statSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { Readable } from 'node:stream'
import { DatabaseSync } from 'node:sqlite'
import { test } from 'node:test'
import type { TestContext } from 'node:test'
import { isRunning, type State } from '../shared/types.ts'
import type { PushTransport } from '../server/push.ts'
import { restore } from '../server/backup.ts'
import { createApp } from '../server/index.ts'
import { hash, openStore } from '../server/store.ts'

const baby = { name: 'Sam', birthDate: '2025-06-20', units: 'metric' }
const start = Date.now() - 60_000
const setupInput = { name: 'Lee', baby }

async function app(t: TestContext, publicOrigin?: string, pushTransport?: PushTransport, extra: { backupDir?: string, backupTime?: string, backupRetentionDays?: string | number } = {}) {
  const dataDir = mkdtempSync(join(tmpdir(), 'nl-tests-'))
  const server = createApp({ dataDir, publicOrigin, pushTransport, ...extra })
  server.listen(0, '127.0.0.1')
  await once(server, 'listening')
  t.after(async () => {
    server.close()
    server.closeAllConnections()
    await once(server, 'close')
    rmSync(dataDir, { recursive: true, force: true })
  })
  const address = server.address()
  assert(address && typeof address !== 'string')
  const url = `http://127.0.0.1:${address.port}`
  const codePath = join(dataDir, 'setup-code')
  const code = readFileSync(codePath, 'utf8').trim()
  function request(path: string, cookie = '', method = 'GET', body?: unknown, headers: Record<string, string> = {}) {
    const prefix = path === 'status' || path === 'shortcut' ? '/api/' : '/api/nl/'
    return fetch(url + prefix + path, {
      method,
      headers: { Cookie: cookie, Origin: publicOrigin ?? url, 'Content-Type': 'application/json', ...headers },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(4000)
    })
  }
  async function api(path: string, cookie = '', method = 'GET', body?: unknown) {
    const res = await request(path, cookie, method, body)
    const result = await res.json()
    assert.equal(res.status, 200, JSON.stringify(result))
    return result
  }
  const state = (cookie: string): Promise<State> => api('state', cookie)
  async function pair(invite?: string, name?: string) {
    const res = invite ? await request('join', '', 'POST', { code: invite, name })
      : await request('setup', '', 'POST', { code, ...setupInput })
    assert.equal(res.status, 200, await res.text())
    return res.headers.get('set-cookie')!.split(';')[0]!
  }
  return { code, codePath, dataDir, url, request, api, state, pair }
}

test('first-run secret is private, single-use and restricted to the configured origin', async t => {
  const { code, codePath, url, request, api, dataDir } = await app(t, 'https://family.example')
  assert.equal(statSync(codePath).mode & 0o777, 0o600)
  assert.deepEqual(await api('status'), { setup: true })
  assert.equal((await request('state')).status, 401)
  assert.equal((await request('stream')).status, 401)
  for (const path of ['/data/setup-code', '/server/index.ts', '/.env', '/data/nurserylog.sqlite']) {
    assert.equal((await fetch(url + path)).status, 404)
  }
  const body = { ...setupInput, code }
  assert.equal((await request('setup', '', 'POST', body, { Origin: 'https://other.example' })).status, 403)
  assert.equal((await request('setup', '', 'POST', body, { 'Content-Type': 'text/plain' })).status, 415)
  assert.equal((await request('setup', '', 'POST', { ...body, code: 'no' })).status, 403)
  const res = await request('setup', '', 'POST', { ...body, code: code.toLowerCase().replaceAll('-', '') })
  assert.equal(res.status, 200)
  const session = res.headers.get('set-cookie')!
  assert.match(session, /^__Secure-nl=/)
  assert(session.includes('Path=/api/nl/;'))
  assert.equal((await fetch(url + '/api/state')).status, 404)
  assert.match(session, /HttpOnly.*SameSite=Strict.*Secure/)
  assert.equal(res.headers.get('cache-control'), 'private, no-store')
  assert(!existsSync(codePath))
  assert.deepEqual(await api('status'), { setup: false })
  assert.equal((await request('setup', '', 'POST', body)).status, 409)
  const db = new DatabaseSync(join(dataDir, 'nurserylog.sqlite'))
  const stored = db.prepare('SELECT hash FROM sessions').get()
  assert(stored && !session.includes(String(stored.hash)))
  db.close()
})

test('one-use caregiver and device codes, owner recovery, access controls and expiry', async t => {
  const { api, request, pair, state, dataDir } = await app(t)
  const owner = await pair()
  const invite = await api('invites', owner, 'POST', { device: false })
  const invalid = await request('join', '', 'POST', { code: invite.code })
  assert.equal(invalid.status, 400)
  assert.match((await invalid.json()).error, /name/)
  const caregiver = await pair(invite.code, 'Jae')
  assert.equal((await request('join', '', 'POST', { code: invite.code, name: 'Pat' })).status, 403)
  assert.equal((await request('invites', caregiver, 'POST', { device: false })).status, 403)
  assert.equal((await request('baby', caregiver, 'PUT', baby)).status, 403)
  const device = await api('invites', caregiver, 'POST', { device: true })
  const second = await pair(device.code)
  assert.deepEqual((await state(second)).me, (await state(caregiver)).me)
  await api('logout', second, 'POST')
  assert.equal((await request('state', second)).status, 401)
  assert.equal((await state(caregiver)).members.length, 2)
  const db = new DatabaseSync(join(dataDir, 'nurserylog.sqlite'))
  const expired = await api('invites', owner, 'POST', { device: true })
  db.exec('UPDATE invites SET expires = 0')
  db.close()
  assert.equal((await request('join', '', 'POST', expired)).status, 403)
  const reopened = openStore(dataDir)
  assert.equal(reopened.isNew(), false)
  const code = reopened.recover()
  reopened.close()
  const replacement = await pair(code)
  assert.deepEqual((await state(replacement)).me, (await state(owner)).me)
  assert.equal((await request('join', '', 'POST', { code })).status, 403)
})

test('shared stream sees edits, rejects conflicts and disconnects a removed caregiver', async t => {
  const { api, request, pair, state } = await app(t)
  const owner = await pair()
  const invite = await api('invites', owner, 'POST', { device: false })
  const caregiver = await pair(invite.code, 'Jae')
  const initial = await state(caregiver)
  const stream = await request('stream', caregiver)
  assert.equal(stream.headers.get('content-type'), 'text/event-stream')
  const reader = stream.body!.pipeThrough(new TextDecoderStream()).getReader()
  const read = async () => (await reader.read()).value
  assert.equal(await read(), `data: ${initial.revision}\n\n`)
  const sleep = { id: randomUUID(), kind: 'sleep', start, running: true }
  await api('entries', owner, 'POST', sleep)
  assert.equal(await read(), `data: ${initial.revision + 1}\n\n`)
  const duplicate = await request('entries', caregiver, 'POST', { ...sleep, id: randomUUID() })
  assert.equal(duplicate.status, 409)
  const route = 'entries/' + sleep.id
  const edit = { ...sleep, version: 1, running: false, end: Date.now() }
  await api(route, caregiver, 'PUT', edit)
  await read()
  assert.equal((await request(route, owner, 'PUT', edit)).status, 409)
  assert.equal((await request(route, owner, 'DELETE', { version: 1 })).status, 409)
  await api('entries', owner, 'POST', sleep)
  await read()
  const current = await state(owner)
  assert.equal(current.revision, initial.revision + 2)
  assert.equal(current.entries.length, 1)
  assert.equal(current.entries[0].updatedBy, initial.me.id)
  assert.equal(current.entries[0].author, current.me.id)
  assert.equal(current.entries[0].kind, 'sleep')
  assert.equal(current.entries[0].end, edit.end)
  await api(route, caregiver, 'DELETE', { version: 2 })
  await read()
  assert.equal((await request('entries', owner, 'POST', sleep)).status, 409)
  assert.deepEqual((await state(owner)).entries, [])
  const extraDevice = await api('invites', caregiver, 'POST', { device: true })
  const { token } = await api('shortcut-token', caregiver, 'POST')
  await api('members/' + initial.me.id, owner, 'DELETE')
  assert.match((await read())!, /^data:/)
  assert.equal((await reader.read()).done, true)
  assert.equal((await request('state', caregiver)).status, 401)
  assert.equal((await request('join', '', 'POST', extraDevice)).status, 403)
  assert.equal((await request('shortcut', '', 'POST', { action: 'status' }, { Authorization: 'Bearer ' + token })).status, 401)
})

test('photos stay authenticated and out of state, survive edits and can be cleared', async t => {
  const { request, pair, state, api } = await app(t)
  const owner = await pair()
  // A 4 × 4 white JPEG.
  const bytes = Buffer.from('/9j/4AAQSkZJRgABAgAAAQABAAD//gAQTGF2YzYzLjI0LjEwMAD/2wBDAAgEBAQEBAUFBQUFBQYGBgYGBgYGBgYGBgYHBwcICAgHBwcGBgcHCAgICAkJCQgICAgJCQoKCgwMCwsODg4RERT/xABLAAEBAAAAAAAAAAAAAAAAAAAABwEBAAAAAAAAAAAAAAAAAAAAABABAAAAAAAAAAAAAAAAAAAAABEBAAAAAAAAAAAAAAAAAAAAAP/AABEIAAQABAMBIgACEQADEQD/2gAMAwEAAhEDEQA/AL+AD//Z', 'base64')
  const record = { id: randomUUID(), kind: 'milestone', start }
  await api('entries', owner, 'POST', { ...record, photo: 'data:image/jpeg;base64,' + bytes.toString('base64') })
  const entry = (await state(owner)).entries[0]
  assert.equal(entry.hasPhoto, true)
  assert(!('photo' in entry))
  const route = 'entries/' + record.id
  const photo = route + '/photo'
  assert.equal((await request(photo)).status, 401)
  await api(route, owner, 'PUT', { ...entry, start: start - 10 })
  const res = await request(photo, owner)
  assert.equal(res.headers.get('content-type'), 'image/jpeg')
  assert.deepEqual(Buffer.from(await res.arrayBuffer()), bytes)
  await api(route, owner, 'PUT', { ...entry, version: 2, title: 'First smile', photo: null })
  assert.equal((await request(photo, owner)).status, 404)
})

test('shortcut tokens are isolated, rotate, and use the shared timers and entries', async t => {
  const { url, api, pair, state } = await app(t)
  const owner = await pair()
  assert.deepEqual(await api('shortcut-token', owner), { active: false })
  const { token } = await api('shortcut-token', owner, 'POST')
  assert.deepEqual(await api('shortcut-token', owner), { active: true })
  function shortcut(action: string, amountMl?: number | string, fields = {}) {
    return fetch(url + '/api/shortcut', {
      method: 'POST', headers: { 'Content-Type': 'application/json', Accept: 'text/plain', Authorization: 'Bearer ' + token },
      body: JSON.stringify({ action, amountMl, ...fields })
    })
  }
  const logged = await shortcut('wet')
  assert.equal(logged.status, 200)
  assert.match(await logged.text(), /wet diaper/)
  assert.equal((await shortcut('bottle')).status, 400)
  for (const action of ['bottle', 'sleep', 'wake', 'nurse-left', 'finish-feed', 'pump', 'finish-pump']) {
    const res = await shortcut(action, '60')
    assert.equal(res.status, 200, await res.text())
  }
  const entries = (await state(owner)).entries
  assert.equal(entries.length, 5)
  assert(!entries.some(isRunning))
  assert.equal(entries.find(entry => entry.kind === 'pump')?.amountMl, 60)
  assert.match(await (await shortcut('status')).text(), /Diaper/)
  for (const [action, value] of [['weight', 3980], ['length', '52,1'], ['head', 36.5]]) {
    assert.equal((await shortcut(String(action), undefined, {value})).status, 200)
  }
  for (const action of ['note','visit','vaccine']) {
    assert.equal((await shortcut(action, undefined, {text:'Test ' + action})).status, 200)
  }
  const updated = (await state(owner)).entries
  assert.ok(updated.some(e => e.kind === 'growth' && e.lengthCm === 52.1))
  assert.ok(updated.some(e => e.kind === 'growth' && e.weightG === 3980))
  assert.ok(updated.some(e => e.kind === 'growth' && e.headCm === 36.5))
  assert.ok(updated.some(e => e.kind === 'vaccine' && e.title === 'Test vaccine'))
  assert.ok(updated.some(e => e.kind === 'visit' && e.note === 'Test visit'))
  assert.equal((await shortcut('length', undefined, {value:-1})).status,400)
  assert.equal((await shortcut('vaccine')).status,400)
  await api('shortcut-token', owner, 'POST')
  assert.equal((await shortcut('dirty')).status, 401)
  await api('shortcut-token', owner, 'DELETE')
  assert.deepEqual(await api('shortcut-token', owner), { active: false })
})

test('malformed and oversized requests leave the household unchanged', async t => {
  const { api, request, pair, state } = await app(t)
  const owner = await pair()
  const initial = await state(owner)
  const id = randomUUID()
  for (const entry of [
    { kind: 'diaper', diaper: 'orange' }, { kind: 'sleep', end: start - 100 },
    { kind: 'feed', method: 'bottle', amountMl: -5 }, { kind: 'growth' }, { kind: 'temperature', tempC: '37' },
    { kind: 'milestone', photo: 'data:image/svg+xml;base64,dGVzdA==' }, { kind: 'note', note: 'a'.repeat(4001) },
    { kind: 'visit', title: ['text'] }, { kind: 'bad' }
  ]) {
    assert.equal((await request('entries', owner, 'POST', { id, start, ...entry })).status, 400)
  }
  assert.equal((await request('baby', owner, 'PUT', { ...baby, birthDate: '2025-02-31' })).status, 400)
  assert.equal((await request('baby', owner, 'PUT', { ...baby, name: 'a'.repeat(35_000) })).status, 413)
  assert.deepEqual(await state(owner), initial)
  await api('baby', owner, 'PUT', { ...baby, name: 'Buddy' })
  assert.equal((await state(owner)).baby.name, 'Buddy')
})

test('the application can round-trip all care fields across devices', async t => {
  const { api, state, pair } = await app(t)
  const owner = await pair()
  const second = await pair((await api('invites', owner, 'POST', { device: true })).code)
  const records = [
    { kind: 'feed', method: 'bottle', milk: 'mixed', amountMl: 88.7 },
    { kind: 'feed', method: 'nursing', side: 'both', end: start + 8000 },
    { kind: 'feed', method: 'solids', food: 'Avocado' },
    { kind: 'diaper', diaper: 'both', color: 'Brown' },
    { kind: 'sleep', end: start + 1100 },
    { kind: 'pump', side: 'left', amountMl: 95 },
    { kind: 'growth', lengthCm: 50.6, weightG: 3290, headCm: 35 },
    { kind: 'milestone', title: 'First smile' },
    { kind: 'visit', title: 'Well check', note: 'Bring chart', start: Date.now() + 3600_000 },
    { kind: 'vaccine', title: 'Visit record', dose: 'First' },
    { kind: 'medicine', title: 'Prescription', dose: 'See label' },
    { kind: 'temperature', tempC: 37.1 },
    { kind: 'note', note: 'Bottles ready.' },
    { kind: 'tummy', end: start + 10_000 }
  ].map(data => ({ id: randomUUID(), start, ...data }))
  for (const entry of records) await api('entries', owner, 'POST', entry)
  const { entries, me } = await state(second)
  assert.equal(entries.length, records.length)
  assert.equal(entries[0].kind, 'visit')
  for (const entry of entries) {
    assert.deepEqual(entry, {
      ...records.find(row => row.id === entry.id), author: me.id, updatedBy: me.id, version: 1, hasPhoto: false
    })
  }
})

test('bad pairing attempts are rate limited without exposing journal data', async t => {
  const { request, api } = await app(t)
  for (let i = 0; i < 20; ++i) assert.equal((await request('join', '', 'POST', { code: 'x' })).status, 403)
  assert.equal((await request('join', '', 'POST', { code: 'x' })).status, 429)
  assert.deepEqual(await api('status'), { setup: true })
})

test('Home Assistant uses a separate owner token limited to care timestamps, timers and quick logging', async t => {
  const {url, pair, api, request, state} = await app(t)
  const owner = await pair()
  const other = await pair((await api('invites', owner, 'POST', {device:false})).code, 'Casey')
  for (const method of ['GET','POST','DELETE']) {
    assert.equal((await request('home-assistant', other, method)).status, 403)
  }
  const {token} = await api('home-assistant', owner, 'POST')
  const home = (key: string, action?: string) => fetch(url + '/api/home-assistant', {
    method:action ? 'POST' : 'GET',
    headers:{Authorization:'Bearer ' + key, 'Content-Type':'application/json'},
    body: action ? JSON.stringify({action}) : undefined
  })
  assert.deepEqual(await api('home-assistant', owner), {active:true, lastContact:null})
  assert.equal((await home((await api('shortcut-token', owner, 'POST')).token)).status, 401)
  assert.equal((await request('shortcut','','POST',{action:'status'},{Authorization:'Bearer ' + token})).status, 401)
  assert.deepEqual(await (await home(token)).json(), {feed:null, diaper:null, sleep:null, pump:null})
  assert.ok((await api('home-assistant', owner)).lastContact)
  for (const action of ['note','weight','visit','status']) assert.equal((await home(token,action)).status, 400)
  await api('entries', other, 'POST', {id:randomUUID(),start,kind:'diaper',diaper:'wet',note:'Private'})
  assert.equal((await home(token,'sleep')).status, 200)
  assert.equal((await home(token,'sleep')).status, 409)
  const {entries, me} = await state(owner)
  assert.equal(entries[0].author, me.id)
  assert.deepEqual(await (await home(token)).json(), {
    feed:null, diaper:{start,end:null,running:false}, sleep:{start:entries[0].start,end:null,running:true}, pump:null
  })
  assert.equal((await home(token,'wake')).status, 200)
  assert.ok((await (await home(token)).json()).sleep.end)
  const replacement = await api('home-assistant', owner, 'POST')
  assert.equal((await home(token)).status, 401)
  await api('home-assistant', owner, 'DELETE')
  assert.equal((await home(replacement.token)).status, 401)
})

function pushClient() {
  const client = createECDH('prime256v1')
  const key = client.generateKeys()
  const auth = randomBytes(16)
  const subscription = {endpoint:'https://fcm.googleapis.com/fcm/send/' + randomUUID(),
    keys:{p256dh:key.toString('base64url'), auth:auth.toString('base64url')}}
  // Decrypt like a receiving browser (RFC 8291), independently of the sender.
  function decrypt(options: RequestInit) {
    const body = Buffer.from(options.body as Uint8Array)
    const sender = body.subarray(21, 86)
    const secret = client.computeSecret(sender)
    const info = Buffer.concat([Buffer.from('WebPush: info\0'),key,sender])
    const material = hkdfSync('sha256', secret, auth, info, 32)
    const derive = (name: string, size: number) => Buffer.from(hkdfSync('sha256', Buffer.from(material), body.subarray(0,16), 'Content-Encoding: ' + name + '\0', size))
    const decipher = createDecipheriv('aes-128-gcm', derive('aes128gcm',16), derive('nonce',12))
    decipher.setAuthTag(body.subarray(-16))
    const plain = Buffer.concat([decipher.update(body.subarray(86,-16)), decipher.final()])
    return JSON.parse(plain.toString().replace(/\x02\x00*$/, ''))
  }
  return {subscription, decrypt}
}

const preferences = {updates:true, feed:0, diaper:0}

test('Web Push encrypts minimal updates, excludes the author’s devices and removes stale endpoints', async t => {
  const sent: {to:string, options:RequestInit}[] = []
  let status = 201
  const {pair, api, request, state, dataDir} = await app(t,'https://family.example', async (to, options) => {
    sent.push({to, options})
    return status
  })
  const owner = await pair()
  const second = await pair((await api('invites', owner, 'POST', {device:true})).code)
  const other = await pair((await api('invites', owner, 'POST', {device:false})).code, 'Alex')
  const client = pushClient()
  const subscribe = (cookie: string, device = pushClient()) => api('push',cookie,'PUT',{preferences, subscription:device.subscription})
  assert.equal((await request('push')).status, 401)
  assert.equal((await api('push', other)).preferences, null)
  const settings = await subscribe(other,client)
  assert.deepEqual(settings.preferences, preferences)
  assert.equal((await subscribe(owner)).publicKey, settings.publicKey)
  await subscribe(second)
  await api('push/test', other, 'POST')
  assert.deepEqual(client.decrypt(sent[0].options), {event:'test'})
  const record = {kind:'note',id:randomUUID(),start,note:'Private details'}
  await api('entries',owner,'POST',record)
  await api('entries',owner,'POST',record)
  await api('entries/' + record.id,owner,'PUT',{...record,version:1,note:'Edited'})
  await api('entries/' + record.id,second,'DELETE',{version:2})
  await t.waitFor(() => assert.ok(sent.length >= 4))
  for (const {to, options} of sent.slice(1)) {
    assert.equal(to, client.subscription.endpoint)
    assert.equal(options.redirect, 'error')
    const headers = new Headers(options.headers)
    assert.equal(headers.get('topic'), null)
    assert.equal(headers.get('content-encoding'), 'aes128gcm')
    assert.ok(headers.get('authorization')?.endsWith('k=' + settings.publicKey))
    assert.deepEqual(client.decrypt(options), {event:'update'})
  }
  await api('push', other, 'DELETE')
  assert.equal((await request('push/test',other,'POST')).status, 404)
  await subscribe(other,client)
  status = 410
  assert.equal((await request('push/test',other,'POST')).status, 502)
  assert.equal((await api('push',other)).preferences, null)
  assert.equal(sent.length,5)
  await subscribe(other,client)
  await api('members/' + (await state(other)).me.id,owner,'DELETE')
  await api('logout',second,'POST')
  const db = new DatabaseSync(join(dataDir,'nurserylog.sqlite'))
  try { assert.equal(db.prepare('SELECT COUNT(*) AS n FROM push_devices').get()?.n,1) }
  finally { db.close() }
})

test('push rejects untrusted endpoints, invalid keys and invalid reminder settings', async t => {
  const {request, pair} = await app(t)
  const owner = await pair()
  const {subscription} = pushClient()
  for (const endpoint of ['https://127.0.0.1/admin','http://fcm.googleapis.com/send','https://fcm.googleapis.com.example/send',
    'https://user@web.push.apple.com/send','https://updates.push.services.mozilla.com:8080/send','data:text/plain,hello']) {
    assert.equal((await request('push',owner,'PUT',{subscription:{...subscription,endpoint},preferences})).status,400)
  }
  for (const changes of [{updates:false}, {feed:-1}, {diaper:50}, {updates:'yes'}]) {
    assert.equal((await request('push',owner,'PUT',{subscription,preferences:{...preferences,...changes}})).status,400)
  }
  assert.equal((await request('push',owner,'PUT',{subscription:{...subscription,keys:{...subscription.keys,p256dh:'A'.repeat(87)}},preferences})).status,400)
})

test('reminders follow finished care, survive restarts and never repeat an interval', async t => {
  const dir = mkdtempSync(join(tmpdir(),'nl-reminders-'))
  const sent: RequestInit[] = []
  const client = pushClient()
  const open = () => openStore(dir,'https://family.example', async (_, options) => { sent.push(options); return 201 })
  let store = open()
  t.after(() => {store.close();rmSync(dir,{recursive:true,force:true})})
  const session = hash(store.setup({...setupInput, code:readFileSync(join(dir,'setup-code'),'utf8')}))
  const owner = store.authenticate(session)!
  const key = store.push.settings(session).publicKey
  store.push.subscribe(session,{subscription:client.subscription, preferences:{updates:false,feed:30,diaper:60}})
  const minute = 60_000
  const now = Date.now()
  const nursing = {id:randomUUID(),kind:'feed',method:'nursing',side:'left',start:now-35*minute}
  store.save(owner,{...nursing,running:true},false)
  store.save(owner,{id:randomUUID(),kind:'diaper',diaper:'wet',start:now},false)
  store.push.reminders(now)
  store.save(owner,{...nursing,version:1,end:now},true)
  store.push.reminders(now+29*minute)
  store.push.reminders(now+30*minute)
  store.push.reminders(now+30*minute)
  await t.waitFor(() => assert.ok(sent.length >= 1))
  assert.deepEqual(client.decrypt(sent[0]), {event:'feed'})
  store.close()
  store = open()
  assert.equal(store.push.settings(session).publicKey,key)
  store.push.reminders(now+31*minute)
  store.push.reminders(now+60*minute)
  await t.waitFor(() => assert.ok(sent.length >= 2))
  assert.deepEqual(client.decrypt(sent[1]), {event:'diaper'})
  store.push.reminders(now+61*minute)
  store.push.reminders(now+366*86400_000)
  assert.equal(store.push.settings(session).preferences,null)
  assert.equal(sent.length,2)
})

test('newborn mode is shared, validated, and preserved across older entries, edits and shortcut feeds', async t => {
  const {request, api, state, pair} = await app(t)
  const owner = await pair()
  const other = await pair((await api('invites',owner,'POST',{device:false})).code,'Alex')
  const defaults = {enabled:false, from:'start', minutes:120}
  assert.deepEqual((await state(other)).newborn,defaults)
  assert.equal((await request('newborn','','PUT',{enabled:true})).status,401)
  assert.equal((await request('newborn',other,'PUT',{enabled:'true'})).status,400)
  const feed = {id:randomUUID(), kind:'feed', method:'bottle', start, amountMl:60}
  for (const nextFeed of [{from:'later',minutes:120}, ...[0,-1,1441,1.5,'120',null].map(minutes=>({from:'start',minutes}))]) {
    assert.equal((await request('entries',owner,'POST',{...feed,newbornEnabled:true,nextFeed})).status,400)
  }
  assert.equal((await request('entries',other,'POST',{...feed,kind:'diaper',diaper:'wet',newbornEnabled:true})).status,400)
  assert.deepEqual((await state(owner)).newborn,defaults)
  const plan = {from:'end', minutes:137}
  const first = {...feed,newbornEnabled:true,nextFeed:plan}
  await api('entries',other,'POST',first)
  assert.deepEqual((await state(owner)).newborn,{enabled:true,...plan})
  const earlier = {...feed,id:randomUUID(),start:start-180000,nextFeed:{from:'start',minutes:60}}
  await api('entries',owner,'POST',earlier)
  assert.deepEqual((await state(other)).newborn,{enabled:true,...plan})
  await api('entries/'+feed.id,owner,'PUT',{...feed,version:1,note:'Updated with a previous app version'})
  const updatedFeed = (await state(other)).entries[0]
  assert.equal(updatedFeed.kind, 'feed')
  assert.deepEqual(updatedFeed.nextFeed,plan)
  assert.equal((await request('entries/'+feed.id,other,'PUT',{...first,version:1,newbornEnabled:false})).status,409)
  assert.equal((await state(owner)).newborn.enabled,true)
  const {token} = await api('shortcut-token',owner,'POST')
  assert.equal((await request('shortcut','','POST',{action:'bottle',amountMl:30},{Authorization:'Bearer '+token})).status,200)
  const latest = (await state(other)).entries[0]
  assert.equal(latest.kind, 'feed')
  assert.deepEqual(latest.nextFeed,plan)
  await api('entries/'+latest.id,other,'DELETE',{version:latest.version})
  await api('entries/'+feed.id,owner,'DELETE',{version:2})
  assert.deepEqual((await state(other)).newborn,{enabled:true,...earlier.nextFeed})
  await api('newborn',other,'PUT',{enabled:false})
  assert.deepEqual((await state(owner)).newborn,{enabled:false,...earlier.nextFeed})
})

test('newborn mode alerts every subscribed caregiver once, including the logging phone, across restart', async t => {
  const dir = mkdtempSync(join(tmpdir(),'nl-newborn-'))
  const phones = [pushClient(),pushClient(),pushClient()]
  const sent: {device:number,event:string}[] = []
  const open = () => openStore(dir,'https://family.example',async (to,options) => {
    const device = phones.findIndex(p => p.subscription.endpoint===to)
    const payload = phones[device].decrypt(options)
    sent.push({device,...payload})
    return 201
  })
  let store = open()
  t.after(() => {store.close();rmSync(dir,{recursive:true,force:true})})
  const session = hash(store.setup({...setupInput,code:readFileSync(join(dir,'setup-code'),'utf8')}))
  const owner = store.authenticate(session)!
  const other = hash(store.join({code:store.invite(null).code,name:'Other'}))
  const tablet = hash(store.join({code:store.invite(owner.id).code}))
  store.push.subscribe(session,{subscription:phones[0].subscription,preferences})
  store.push.subscribe(other,{subscription:phones[1].subscription,preferences:{updates:false,feed:30,diaper:60}})
  store.setNewbornEnabled(true)
  store.push.subscribe(tablet,{subscription:phones[2].subscription,preferences:{updates:false,feed:0,diaper:0}})
  const minute = 60_000
  const now = Date.now()
  const nursing = {id:randomUUID(),kind:'feed',method:'nursing',side:'left',start:now}
  store.save(owner,{...nursing,running:true},false)
  store.save(owner,{id:randomUUID(),kind:'diaper',diaper:'wet',start:now},false)
  await store.push.reminders(now+30*minute)
  await store.push.reminders(now+60*minute)
  assert.equal(sent.length,1)
  assert.deepEqual(sent.shift(),{device:1,event:'diaper'})
  await store.push.reminders(now+120*minute-1)
  assert.equal(sent.length,0)
  await store.push.reminders(now+120*minute)
  await store.push.reminders(now+120*minute)
  assert.equal(sent.length,3)
  const expected = [0,1,2].map(device=>({device,event:'feed'}))
  assert.deepEqual(sent.sort((a,b)=>a.device-b.device),expected)
  store.close()
  store = open()
  await store.push.reminders(now+121*minute)
  const endPlan = {from:'end',minutes:145}
  store.save(owner,{...nursing,version:1,running:true,nextFeed:endPlan},true)
  await store.push.reminders(now+145*minute)
  store.save(owner,{...nursing,version:2,end:now+minute},true)
  await store.push.reminders(now+146*minute-1)
  assert.equal(sent.length,3)
  store.logout(tablet)
  await store.push.reminders(now+146*minute)
  assert.equal(sent.length,5)
  assert.deepEqual(sent.slice(3).sort((a,b)=>a.device-b.device),expected.slice(0,2))
  store.save(owner,{id:randomUUID(),kind:'feed',method:'bottle',amountMl:60,start:now+2*minute,nextFeed:{from:'start',minutes:180}},false)
  store.setNewbornEnabled(false)
  await store.push.reminders(now+182*minute)
  assert.equal(sent.length,5)
})

test('deleting a feed restores the countdown of a feed logged before newborn mode', async t => {
  const {api, state, pair} = await app(t)
  const owner = await pair()
  const first = {id:randomUUID(), kind:'feed', method:'bottle', amountMl:60, start:start-15*60_000}
  await api('entries',owner,'POST',first)
  await api('newborn',owner,'PUT',{enabled:true})
  const original = (await state(owner)).newborn
  const latest = {...first,id:randomUUID(),start,nextFeed:{from:'end',minutes:30}}
  await api('entries',owner,'POST',latest)
  assert.deepEqual((await state(owner)).newborn,{enabled:true,...latest.nextFeed})
  await api('entries/'+latest.id,owner,'DELETE',{version:1})
  assert.deepEqual((await state(owner)).newborn,original)
  await api('entries',owner,'POST',first)
  assert.equal((await state(owner)).entries.length,1)
})

test('matching start times use the same latest feed for the journal, Home Assistant and reminders', async t => {
  const dir = mkdtempSync(join(tmpdir(),'nl-ties-'))
  let sent = 0
  const store = openStore(dir,'https://family.example',async () => {sent++; return 201})
  t.after(() => {store.close();rmSync(dir,{recursive:true,force:true})})
  const session = hash(store.setup({...setupInput,code:readFileSync(join(dir,'setup-code'),'utf8')}))
  const owner = store.authenticate(session)!
  store.push.subscribe(session,{subscription:pushClient().subscription,preferences:{...preferences,feed:30}})
  const now = Date.now()
  const minute = 60_000
  const feed = {kind:'feed',method:'bottle',amountMl:60,start:now-10*minute}
  for (const ago of [6,2]) store.save(owner,{...feed,id:randomUUID(),end:now-ago*minute},false)
  const newest = store.state(owner).entries[0]
  assert.equal(newest.kind, 'feed')
  assert.equal(newest.end,now-2*minute)
  assert.equal(store.lastCare('feed')?.end,now-2*minute)
  await store.push.reminders(now+24*minute)
  assert.equal(sent,0)
  await store.push.reminders(now+28*minute)
  assert.equal(sent,1)
})

test('invalid Web Push contact settings fail before the server creates any journal files', t => {
  const dataDir = mkdtempSync(join(tmpdir(),'nl-vapid-'))
  t.after(() => rmSync(dataDir,{recursive:true,force:true}))
  for (const bad of ['parent@example.com','mailto:','mailto:parent','http://example.com','https://user:pass@example.com']) {
    assert.throws(() => createApp({dataDir, vapidSubject: bad}),/VAPID_SUBJECT/)
    assert.equal(existsSync(join(dataDir,'nurserylog.sqlite')),false)
  }
  for (const valid of ['mailto:parent+alerts@example.com','https://example.com/contact','']) {
    const server = createApp({dataDir, publicOrigin:'https://family.example', vapidSubject: valid})
    server.close()
  }
})

test('bulk import validates atomically, skips duplicates, preserves newborn mode and updates streams without push spam', async t => {
  let pushes = 0
  const { api, request, pair, state } = await app(t, 'https://family.example', async () => { pushes++; return 201 })
  const owner = await pair()
  const invite = await api('invites', owner, 'POST', { device: false })
  const caregiver = await pair(invite.code, 'Jae')
  await api('newborn', owner, 'PUT', { enabled: true })
  // Set up an active recent feed with custom newborn schedule before subscribing caregiver push
  const recentFeed = { id: randomUUID(), kind: 'feed', method: 'bottle', amountMl: 90, start: start - 5 * 60_000, nextFeed: { from: 'end', minutes: 150 } }
  await api('entries', owner, 'POST', recentFeed)
  const expectedNewborn = (await state(owner)).newborn
  await api('push', caregiver, 'PUT', { subscription: pushClient().subscription, preferences: { updates: true, feed: 0, diaper: 0 } })
  pushes = 0

  const stream = await request('stream', caregiver)
  const reader = stream.body!.pipeThrough(new TextDecoderStream()).getReader()
  const read = async () => (await reader.read()).value
  const beforeRev = (await state(owner)).revision
  assert.equal(await read(), `data: ${beforeRev}\n\n`)

  const historical = [
    { id: randomUUID(), kind: 'sleep', start: start - 3 * 3600_000, end: start - 2 * 3600_000, note: 'Imported nap' },
    { id: randomUUID(), kind: 'feed', method: 'bottle', amountMl: 120, milk: 'formula', start: start - 4 * 3600_000 },
    { id: randomUUID(), kind: 'diaper', diaper: 'both', color: 'Yellow', start: start - 5 * 3600_000 },
  ]
  const firstImport = await api('entries/import', owner, 'POST', { entries: historical })
  assert.deepEqual(firstImport, { imported: 3, skipped: 0 })
  assert.equal(await read(), `data: ${beforeRev + 1}\n\n`)
  assert.equal(pushes, 0)

  // Newborn mode must stay intact after historical feed import
  const after = await state(owner)
  assert.equal(after.entries.length, 4)
  assert.deepEqual(after.newborn, expectedNewborn)

  // Re-importing the exact same entries with new UUIDs skips all by fingerprint without bumping revision
  const duplicateBatch = historical.map(e => ({ ...e, id: randomUUID() }))
  const secondImport = await api('entries/import', owner, 'POST', { entries: duplicateBatch })
  assert.deepEqual(secondImport, { imported: 0, skipped: 3 })
  assert.equal((await state(owner)).revision, beforeRev + 1)

  // Invalid entry in batch rolls back entire transaction atomically
  const invalidBatch = [
    { id: randomUUID(), kind: 'diaper', diaper: 'wet', start: start - 6 * 3600_000 },
    { id: randomUUID(), kind: 'sleep', start: start - 7 * 3600_000, running: true },
  ]
  assert.equal((await request('entries/import', owner, 'POST', { entries: invalidBatch })).status, 400)
  assert.equal((await state(owner)).entries.length, 4)

  // Empty batch and unauthenticated requests (even with oversized/invalid bodies) are rejected before body parsing
  assert.equal((await request('entries/import', owner, 'POST', { entries: [] })).status, 400)
  assert.equal((await request('entries/import', '', 'POST', { entries: historical })).status, 401)
  const unauthHuge = await request('entries/import', '', 'POST', undefined, { 'Content-Length': '99999999', 'Content-Type': 'text/plain' })
  assert.equal(unauthHuge.status, 401)

  // Distinct precision values within the same minute and pipe characters do not collide on import
  const closeBottles = [
    { id: randomUUID(), kind: 'feed', method: 'bottle', amountMl: 60.1, start: start - 8 * 3600_000 },
    { id: randomUUID(), kind: 'feed', method: 'bottle', amountMl: 60.4, start: start - 8 * 3600_000 + 15_000 },
    { id: randomUUID(), kind: 'medicine', title: 'A|B', dose: 'C', start: start - 8 * 3600_000 },
    { id: randomUUID(), kind: 'medicine', title: 'A', dose: 'B|C', start: start - 8 * 3600_000 },
  ]
  assert.deepEqual(await api('entries/import', owner, 'POST', { entries: closeBottles }), { imported: 4, skipped: 0 })
})

test('importing a newer feed after deleting a customized feed preserves the effective newborn schedule', async t => {
  const { api, pair, state } = await app(t)
  const owner = await pair()
  await api('newborn', owner, 'PUT', { enabled: true })
  const feed90 = { id: randomUUID(), kind: 'feed', method: 'bottle', amountMl: 60, start: start - 30 * 60_000, nextFeed: { from: 'start', minutes: 90 } }
  const feed180 = { id: randomUUID(), kind: 'feed', method: 'bottle', amountMl: 60, start: start - 20 * 60_000, nextFeed: { from: 'end', minutes: 180 } }
  await api('entries', owner, 'POST', feed90)
  await api('entries', owner, 'POST', feed180)
  await api('entries/' + feed180.id, owner, 'DELETE', { version: 1 })
  assert.deepEqual((await state(owner)).newborn, { enabled: true, from: 'start', minutes: 90 })

  // Importing a feed newer than feed90 must keep the active 90m-from-start schedule, not revert to deleted 180m
  const importedNewer = { id: randomUUID(), kind: 'feed', method: 'bottle', amountMl: 75, start: start - 10 * 60_000 }
  assert.deepEqual(await api('entries/import', owner, 'POST', { entries: [importedNewer] }), { imported: 1, skipped: 0 })
  assert.deepEqual((await state(owner)).newborn, { enabled: true, from: 'start', minutes: 90 })
})

test('invalid backup settings fail before the server creates any journal files', t => {
  const dataDir = mkdtempSync(join(tmpdir(), 'nl-backup-cfg-'))
  t.after(() => rmSync(dataDir, { recursive: true, force: true }))
  assert.throws(() => createApp({ dataDir, backupTime: '99:99' }), /BACKUP_TIME/)
  assert.throws(() => createApp({ dataDir, backupRetentionDays: '0' }), /BACKUP_RETENTION_DAYS/)
  assert.throws(() => createApp({ dataDir, backupDir: dataDir }), /DATA_DIR/)
  assert.equal(existsSync(join(dataDir, 'nurserylog.sqlite')), false)
})

test('owner backup routes run off-thread snapshots, stream verified downloads and never leak paths', async t => {
  const backupRoot = mkdtempSync(join(tmpdir(), 'nl-backup-dest-'))
  const backupDir = join(backupRoot, 'nas-share')
  const restoredDir = join(backupRoot, 'restored')
  mkdirSync(backupDir, { mode: 0o700 })
  t.after(() => rmSync(backupRoot, { recursive: true, force: true }))

  const { api, request, pair } = await app(t, undefined, undefined, { backupDir, backupTime: '02:30', backupRetentionDays: 14 })
  const owner = await pair()
  const caregiver = await pair((await api('invites', owner, 'POST', { device: false })).code, 'Jae')

  assert.equal((await request('backups')).status, 401)
  assert.equal((await request('backups/download')).status, 401)
  assert.equal((await request('backups', caregiver)).status, 403)
  assert.equal((await request('backups', caregiver, 'POST')).status, 403)
  assert.equal((await request('backups/download', caregiver)).status, 403)

  const initial = await api('backups', owner)
  assert.equal(initial.configured, true)
  assert.equal(initial.destinationReady, true)
  assert.equal(initial.schedule, '02:30')
  assert.equal(initial.retentionDays, 14)
  assert.equal(initial.lastSuccessAt, null)
  assert.equal(initial.snapshotCount, 0)
  assert.equal(JSON.stringify(initial).includes(backupRoot), false)

  const feed = { id: randomUUID(), kind: 'feed', method: 'bottle', amountMl: 110, start }
  await api('entries', owner, 'POST', feed)

  const after = await api('backups', owner, 'POST')
  assert.ok(after.lastSuccessAt)
  assert.ok(after.lastSizeBytes > 0)
  assert.equal(after.snapshotCount, 1)
  assert.equal(after.lastError, null)
  assert.equal(readdirSync(backupDir).length, 1)

  const downloadRes = await request('backups/download', owner)
  assert.equal(downloadRes.status, 200)
  assert.equal(downloadRes.headers.get('content-type'), 'application/vnd.sqlite3')
  assert.equal(downloadRes.headers.get('cache-control'), 'private, no-store')
  assert.match(downloadRes.headers.get('content-disposition') ?? '', /^attachment; filename="nurserylog-\d{4}-\d\d-\d\d\.sqlite"$/)
  const downloaded = Buffer.from(await downloadRes.arrayBuffer())
  await restore(restoredDir, Readable.from(downloaded))
  const restored = openStore(restoredDir)
  try {
    const recovered = restored.join({ code: restored.recover() })
    assert.ok(restored.state(restored.authenticate(hash(recovered))!).entries.some(e => e.id === feed.id))
  } finally {
    restored.close()
  }

  // Simulate NAS unmount and verify sanitized failure status without leaking host paths
  rmSync(backupDir, { recursive: true, force: true })
  const failed = await request('backups', owner, 'POST')
  assert.equal(failed.status, 502)
  const failedBody = await failed.json()
  assert.match(failedBody.error, /not found/i)
  assert.equal(failedBody.error.includes(backupRoot), false)
  const statusAfterFail = await api('backups', owner)
  assert.equal(statusAfterFail.destinationReady, false)
  assert.equal(statusAfterFail.lastSuccessAt, after.lastSuccessAt)
  assert.match(statusAfterFail.lastError, /not found/i)
  assert.equal(JSON.stringify(statusAfterFail).includes(backupRoot), false)
})
