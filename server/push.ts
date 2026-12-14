import { ECDH, generateKeyPairSync } from 'node:crypto'
import type { DatabaseSync } from 'node:sqlite'
import { buildPushPayload, type PushSubscription } from '@block65/webcrypto-web-push'
import { reminderMinutes, type Preferences } from '../shared/notifications.ts'
import { check, object, required } from './validate.ts'

type Event = 'update' | 'feed' | 'diaper' | 'test'
type Device = { session: string, endpoint: string, p256dh: string, auth: string,
  feed: number, diaper: number, sentFeed: number, sentDiaper: number }
type LastCare = (kind: string, now: number) => {start: number, end: number | null, running: boolean} | null
export type PushTransport = (endpoint: string, options: RequestInit) => Promise<number>

const send: PushTransport = async (endpoint, options) => {
  const res = await fetch(endpoint, options)
  await res.body?.cancel()
  return res.status
}

function subscription(input: unknown): PushSubscription {
  const data = object(input)
  const endpoint = required(data.endpoint, 'the push endpoint', 4096)
  // A subscription is user input. Only contact known browser push services.
  const url = URL.canParse(endpoint) ? new URL(endpoint) : null
  check(url && url.protocol === 'https:' && !url.port && !url.username && !url.password && !url.hash
    && url.pathname.length > 1 && (['fcm.googleapis.com', 'updates.push.services.mozilla.com', 'web.push.apple.com'].includes(url.hostname)
      || url.hostname.endsWith('.push.apple.com') || url.hostname.endsWith('.notify.windows.com')),
  'This browser’s push service is not supported.')
  const keys = object(data.keys)
  const p256dh = required(keys.p256dh, 'the device key', 87)
  const auth = required(keys.auth, 'the device secret', 22)
  check(/^[\w-]{87}$/.test(p256dh) && /^[\w-]{22}$/.test(auth) && Buffer.from(p256dh, 'base64url')[0] === 4,
    'Invalid push subscription.')
  let valid = false
  try { valid = !!ECDH.convertKey(Buffer.from(p256dh, 'base64url'), 'prime256v1') } catch {}
  check(valid, 'Invalid device key.')
  return {endpoint:url.href, keys:{p256dh,auth}, expirationTime:null}
}

function preferences(input: unknown, newborn: boolean): Preferences {
  const { updates, feed, diaper } = object(input)
  check(typeof updates === 'boolean' && typeof feed === 'number' && reminderMinutes.includes(feed)
    && typeof diaper === 'number' && reminderMinutes.includes(diaper), 'Choose valid reminder intervals.')
  check(newborn || updates || feed || diaper, 'Choose at least one notification.')
  return {updates, feed, diaper}
}

export function createPush(db: DatabaseSync, lastCare: LastCare, newbornSchedule: () => { enabled: boolean, due?: number },
  subject: string, transport = send) {
  db.exec(`
    CREATE TABLE IF NOT EXISTS push_keys (
      id INTEGER PRIMARY KEY CHECK(id=1), privateKey TEXT NOT NULL, publicKey TEXT NOT NULL
    ) STRICT;
    CREATE TABLE IF NOT EXISTS push_devices (
      session TEXT PRIMARY KEY REFERENCES sessions(hash) ON DELETE CASCADE,
      endpoint TEXT NOT NULL UNIQUE, p256dh TEXT NOT NULL, auth TEXT NOT NULL,
      updates INTEGER NOT NULL, feed INTEGER NOT NULL, diaper INTEGER NOT NULL,
      sentFeed INTEGER NOT NULL, sentDiaper INTEGER NOT NULL
    ) STRICT;
  `)
  function keys() {
    let row = db.prepare('SELECT * FROM push_keys').get()
    if (!row) {
      const pair = generateKeyPairSync('ec', { namedCurve:'prime256v1' })
      const jwk = pair.privateKey.export({format:'jwk'})
      const publicKey = Buffer.concat([Buffer.of(4), Buffer.from(jwk.x!, 'base64url'), Buffer.from(jwk.y!, 'base64url')]).toString('base64url')
      db.prepare('INSERT OR IGNORE INTO push_keys VALUES (1,?,?)').run(jwk.d!, publicKey)
      row = db.prepare('SELECT * FROM push_keys').get()!
    }
    return {subject, publicKey: String(row.publicKey), privateKey: String(row.privateKey)}
  }
  const active = `SELECT d.* FROM push_devices d JOIN sessions s ON s.hash=d.session
    JOIN members m ON m.id=s.member WHERE s.expires > ? AND NOT m.revoked`
  let closed = false
  async function deliver(device: Device, event: Event) {
    const {endpoint, session, auth, p256dh} = device
    try {
      // The encrypted message contains only the event category. No journal data or identifiers.
      const payload = await buildPushPayload({data:{event}, options:{ttl:300}},
        {endpoint, expirationTime:null, keys:{auth, p256dh}}, keys())
      if (closed || !db.prepare('SELECT 1 FROM push_devices WHERE session=? AND endpoint=?').get(session,endpoint)) return false
      const status = await transport(endpoint, {...payload, redirect:'error', signal:AbortSignal.timeout(10_000)})
      if (!closed && (status === 404 || status === 410)) {
        db.prepare('DELETE FROM push_devices WHERE session=? AND endpoint=?').run(session, endpoint)
      }
      return status >= 200 && status < 300
    } catch { return false }
  }

  return {
    close() { closed = true },
    settings(session: string) {
      const row = db.prepare('SELECT updates,feed,diaper FROM push_devices WHERE session=?').get(session)
      return {publicKey: keys().publicKey, preferences: row ?
        {updates:!!row.updates, feed:Number(row.feed), diaper:Number(row.diaper)} : null}
    },
    subscribe(session: string, data: Record<string,unknown>) {
      const {endpoint, keys} = subscription(data.subscription)
      const prefs = preferences(data.preferences, newbornSchedule().enabled)
      const now = Date.now()
      // Re-pairing a browser replaces any association with its previous session.
      db.prepare('INSERT OR REPLACE INTO push_devices VALUES(?,?,?,?,?,?,?,?,?)')
        .run(session, endpoint, keys.p256dh, keys.auth, +prefs.updates, prefs.feed, prefs.diaper, now, now)
    },
    remove(session: string) {
      db.prepare('DELETE FROM push_devices WHERE session=?').run(session)
    },
    async test(session: string) {
      const device = db.prepare(active + ' AND d.session=?').get(Date.now(), session)
      check(device, 'Enable notifications on this device first.', 404)
      check(await deliver(device as Device,'test'), 'The push service could not accept the test. Check your connection or reconnect notifications.', 502)
    },
    updates(actor: string) {
      for (const row of db.prepare(active + ' AND d.updates AND s.member != ?').all(Date.now(), actor)) {
        void deliver(row as Device, 'update')
      }
    },
    reminders(now = Date.now()) {
      db.prepare('DELETE FROM sessions WHERE expires <= ?').run(now)
      const devices = db.prepare(active).all(now) as Device[]
      if (!devices.length) return
      const newborn = newbornSchedule()
      const deliveries: Promise<boolean>[] = []
      for (const kind of ['feed', 'diaper'] as const) {
        // One shared deadline replaces per-device feed intervals, including for the author.
        const shared = kind === 'feed' && newborn.enabled
        const entry = shared ? null : lastCare(kind, now)
        if (!shared && (!entry || entry.running)) continue
        const sent = kind === 'feed' ? 'sentFeed' : 'sentDiaper'
        for (const device of devices) {
          const minutes = device[kind]
          const due = shared ? newborn.due : entry && minutes ? (entry.end ?? entry.start) + minutes * 60_000 : undefined
          if (due == null || due > now || due <= device[sent] || now - due > 15 * 60_000) continue
          // Claim a reminder first so a second tick or a restart cannot duplicate it.
          const claim = db.prepare(`UPDATE push_devices SET ${sent}=? WHERE session=? AND ${sent} < ?`).run(due, device.session, due)
          if (claim.changes) deliveries.push(deliver(device, kind))
        }
      }
      return Promise.all(deliveries)
    }
  }
}
