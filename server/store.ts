import { createHash, randomBytes, randomUUID, timingSafeEqual } from 'node:crypto'
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { DatabaseSync } from 'node:sqlite'
import { entryLimits, type Entry, type EntryInput, type FeedEntryInput, type Member, type NewbornMode, type State } from '../shared/types.ts'
import { spokenDuration } from '../shared/format.ts'
import { defaultNewborn, effectiveNewborn, feedTiming, finalizeFeedSchedule, latestFeed, nextFeedAt, prepareFeedWrite } from '../shared/newborn.ts'
import { entryFingerprint } from '../shared/import.ts'
import { initSchema, pruneExpiredSessions } from './schema.ts'
import { babyProfile, check, object, required, validateEntry } from './validate.ts'
import { createPush, type PushTransport } from './push.ts'

const day = 86400_000
export const sessionSeconds = 365 * 86400
export const hash = (value: string) => createHash('sha256').update(value).digest('hex')
const secret = () => randomBytes(32).toString('base64url')
const invalid = 'This code is incorrect, expired, or already used.'
const homeAssistantActions = new Set(['wet', 'dirty', 'both', 'sleep', 'wake', 'nurse-left', 'nurse-right', 'finish-feed', 'pump', 'finish-pump', 'bottle'])

function newCode() {
  const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'
  return Array.from(randomBytes(16), (byte, i) =>
    (i && i % 4 === 0 ? '-' : '') + alphabet[byte & 31]).join('')
}

function codeHash(input: unknown) {
  return hash(required(input, 'a code').replace(/[\s-]/g, '').toUpperCase())
}

function member(row: Record<string, unknown>): Member {
  return { id: String(row.id), name: String(row.name), owner: !!row.owner, revoked: !!row.revoked }
}

const recentFirst = "json_extract(body,'$.start') DESC, rowid DESC"
const fields = 'body,author,updatedBy,version,photo IS NOT NULL AS hasPhoto'
function deserialize(row: Record<string, unknown>): Entry {
  const { body, hasPhoto, ...metadata } = row
  return { ...JSON.parse(String(body)), ...metadata, hasPhoto: !!hasPhoto }
}

export type ActionChannel = 'shortcut' | 'home-assistant'

export function openStore(dataDir: string, subject = 'http://127.0.0.1', transport?: PushTransport) {
  mkdirSync(dataDir, { recursive: true, mode: 0o700 })
  const db = new DatabaseSync(join(dataDir, 'nurserylog.sqlite'))
  initSchema(db)

  const setupPath = join(dataDir, 'setup-code')
  const isNew = () => !db.prepare('SELECT 1 FROM household').get()
  if (isNew() && !existsSync(setupPath)) {
    writeFileSync(setupPath, newCode() + '\n', { flag: 'wx', mode: 0o600 })
  } else if (!isNew()) {
    rmSync(setupPath, { force: true })
  }

  const changes = db.prepare('SELECT total_changes() AS count')
  function change<T>(write: () => T): T {
    db.exec('BEGIN IMMEDIATE')
    try {
      const before = changes.get()!.count
      const result = write()
      if (changes.get()!.count !== before) db.exec('UPDATE household SET revision = revision + 1')
      db.exec('COMMIT')
      return result
    } catch (e) {
      db.exec('ROLLBACK')
      throw e
    }
  }

  function addMember(name: unknown, owner: boolean) {
    const id = randomUUID()
    db.prepare('INSERT INTO members(id,name,owner) VALUES(?,?,?)').run(id, required(name, 'your name'), +owner)
    return id
  }

  function session(id: string) {
    const token = secret()
    pruneExpiredSessions(db)
    db.prepare('INSERT INTO sessions VALUES(?,?,?)').run(hash(token), id, Date.now() + sessionSeconds * 1000)
    return token
  }

  function invite(id: string | null, ttl = day) {
    const code = newCode()
    const expiresAt = Date.now() + ttl
    db.prepare('DELETE FROM invites WHERE expires <= ?').run(Date.now())
    db.prepare('INSERT INTO invites VALUES(?,?,?)').run(codeHash(code), id, expiresAt)
    return { code, expiresAt }
  }

  function authenticate(digest: string, shortcut = false) {
    const row = shortcut
      ? db.prepare('SELECT * FROM members WHERE shortcut = ? AND NOT revoked').get(digest)
      : db.prepare(`SELECT m.* FROM members m JOIN sessions s ON s.member = m.id
          WHERE s.hash = ? AND s.expires > ? AND NOT m.revoked`).get(digest, Date.now())
    return row && member(row)
  }

  function active(kind: string) {
    const row = db.prepare(`SELECT ${fields} FROM entries WHERE json_extract(body,'$.running') = 1
      AND json_extract(body,'$.kind') = ?`).get(kind)
    return row && deserialize(row)
  }

  const latest = db.prepare(`SELECT json_extract(body,'$.start') AS start, json_extract(body,'$.end') AS end,
      json_extract(body,'$.running') AS running FROM entries WHERE json_extract(body,'$.kind') = ?
      AND json_extract(body,'$.start') <= ? ORDER BY ${recentFirst} LIMIT 1`)
  function lastCare(kind: string, now = Date.now()) {
    const row = active(kind) ?? latest.get(kind, now + entryLimits.plannedThresholdMs)
    if (!row) return null
    const end = 'end' in row && row.end ? Number(row.end) : null
    const running = 'running' in row && !!row.running
    return { start: Number(row.start), end, running }
  }

  // Use the newest feed by start time, even if an older timer was left running.
  const latestFeedQuery = db.prepare(`SELECT body FROM entries WHERE json_extract(body,'$.kind') = 'feed'
    ORDER BY ${recentFirst} LIMIT 1`)
  function newestFeed(): FeedEntryInput | undefined {
    const row = latestFeedQuery.get()
    return row ? JSON.parse(String(row.body)) as FeedEntryInput : undefined
  }
  function storedNewborn(): NewbornMode {
    const row = db.prepare('SELECT settings FROM newborn_mode').get()
    return row ? JSON.parse(String(row.settings)) as NewbornMode : defaultNewborn
  }
  function newborn(feed = newestFeed()): NewbornMode {
    return effectiveNewborn(storedNewborn(), feed)
  }
  function setNewborn(settings: NewbornMode) {
    db.prepare('INSERT OR REPLACE INTO newborn_mode VALUES(1,?)').run(JSON.stringify(settings))
  }
  function newbornSchedule() {
    const feed = newestFeed()
    const settings = newborn(feed)
    return { enabled: settings.enabled, due: nextFeedAt(settings, feed) }
  }

  function save(me: Member, input: Record<string, unknown>, update: boolean) {
    const previous = typeof input.id === 'string'
      ? db.prepare('SELECT initialHash,version,body,photo IS NOT NULL AS hasPhoto FROM entries WHERE id = ?').get(input.id)
      : undefined
    const retainingPhoto = update && input.photo === undefined && !!previous?.hasPhoto
    const validated = validateEntry(input, retainingPhoto)
    let entry: EntryInput = validated.entry
    const { photo } = validated
    const { id, kind } = entry
    // Match retries against the submitted fields, independent of later changes to family defaults.
    const initialHash = hash(JSON.stringify(entry) + (input.newbornEnabled ?? '') + me.id + (photo ? photo.toString('base64') : ''))
    if (update) {
      check(previous?.body, 'This entry was removed.', 404)
      check(previous.version === input.version, 'Someone changed this entry. Reopen it before saving.', 409)
    } else if (previous) {
      check(previous.body && previous.initialHash === initialHash, 'This entry already exists or was removed.', 409)
      return { id, version: previous.version }
    }
    if ('running' in entry && entry.running) {
      const current = active(kind)
      check(!current || current.id === id, 'This timer is already running. Refresh to see it.', 409)
    }
    const priorFeed = kind === 'feed' ? newestFeed() : undefined
    if (entry.kind === 'feed') {
      const previousBody = update && previous?.body ? JSON.parse(String(previous.body)) as FeedEntryInput : undefined
      const prepared = prepareFeedWrite({
        entry,
        stored: storedNewborn(),
        previous: previousBody,
        priorLatest: priorFeed,
        newbornEnabled: typeof input.newbornEnabled === 'boolean' ? input.newbornEnabled : undefined,
      })
      entry = prepared.entry
      if (prepared.settingsToSave) setNewborn(prepared.settingsToSave)
    }
    const body = JSON.stringify(entry)
    if (update) {
      db.prepare(`UPDATE entries SET body = ?, updatedBy = ?, version = version + 1,
          photo = CASE WHEN ? THEN photo ELSE ? END WHERE id = ?`)
        .run(body, me.id, +(photo === undefined), photo ?? null, id)
    } else {
      db.prepare('INSERT INTO entries VALUES(?,?,?,?,1,?,?)').run(id, body, me.id, me.id, photo ?? null, initialHash)
    }
    if (entry.kind === 'feed') {
      const finalized = finalizeFeedSchedule({
        entry,
        stored: storedNewborn(),
        priorLatest: priorFeed,
        isNewest: newestFeed()?.id === id,
      })
      if (finalized.backfillPriorFeed) {
        db.prepare('UPDATE entries SET body=? WHERE id=?').run(JSON.stringify(finalized.backfillPriorFeed), finalized.backfillPriorFeed.id)
      }
      if (finalized.settingsToSave) setNewborn(finalized.settingsToSave)
    }
    return { id, version: Number(previous?.version ?? 0) + 1 }
  }

  function runAction(me: Member, channel: ActionChannel, input: Record<string, unknown>): { message: string, changed: boolean } {
    const { action } = input
    if (channel === 'home-assistant') {
      check(typeof action === 'string' && homeAssistantActions.has(action), 'Unsupported Home Assistant action.')
    }
    if (action === 'status') {
      const last = db.prepare(`SELECT ${fields} FROM entries WHERE json_extract(body,'$.kind') = ?
        ORDER BY ${recentFirst} LIMIT 1`)
      const message = (['feed', 'diaper', 'sleep'] as const).map(kind => {
        const row = last.get(kind)
        if (!row) return `No ${kind} recorded.`
        const entry = deserialize(row)
        const end = 'end' in entry ? entry.end : undefined
        const running = 'running' in entry && entry.running
        const minutes = Math.max(0, Math.floor((Date.now() - (end ?? entry.start)) / 60_000))
        const when = spokenDuration(minutes)
        const title = { feed: 'Feed', diaper: 'Diaper', sleep: 'Sleep' }[kind]
        return running ? `${title} in progress for ${when}.` : `${title}${end ? ' ended' : ''} ${when} ago.`
      }).join(' ')
      return { message, changed: false }
    }
    const numeric = (v: unknown) =>
      typeof v === 'string' && /^\d+([.,]\d+)?$/.test(v) ? Number(v.replace(',', '.')) : v
    const amountMl = numeric(input.amountMl)
    const now = Date.now()
    const message = change(() => {
      let entry: EntryInput
      let reply: string
      const base = { id: randomUUID(), start: now }
      if (action === 'wet' || action === 'dirty' || action === 'both') {
        entry = { ...base, kind: 'diaper', diaper: action }
        reply = `Logged a ${action === 'both' ? 'wet and dirty' : action} diaper.`
      } else if (action === 'sleep' || action === 'pump') {
        entry = { ...base, kind: action, running: true }
        reply = action === 'sleep' ? 'Sleep timer started.' : 'Pumping timer started.'
      } else if (action === 'bottle') {
        check(typeof amountMl === 'number', 'Enter the bottle amount in milliliters.')
        entry = { ...base, kind: 'feed', method: 'bottle', amountMl }
        reply = `Logged a ${amountMl} mL bottle.`
      } else if (action === 'nurse-left' || action === 'nurse-right') {
        const side = action === 'nurse-left' ? 'left' : 'right'
        entry = { ...base, kind: 'feed', method: 'nursing', side, running: true }
        reply = `Started nursing on the ${side}.`
      } else if (action === 'weight' || action === 'length' || action === 'head') {
        const value = numeric(input.value)
        check(typeof value === 'number', 'Enter a measurement.')
        entry = {
          ...base,
          kind: 'growth',
          ...(action === 'weight' ? { weightG: value } : action === 'length' ? { lengthCm: value } : { headCm: value }),
        }
        reply = `Logged ${action === 'head' ? 'head circumference' : action} of ${value} ${action === 'weight' ? 'g' : 'cm'}.`
      } else if (action === 'visit' || action === 'note' || action === 'vaccine') {
        entry = action === 'vaccine'
          ? { ...base, kind: action, title: required(input.text, 'the vaccine name', entryLimits.maxText) }
          : { ...base, kind: action, note: required(input.text, 'a note', entryLimits.maxNote) }
        reply = action === 'vaccine' ? 'Vaccine logged.' : action === 'visit' ? 'Visit note saved.' : 'Note saved.'
      } else {
        check(action === 'wake' || action === 'finish-feed' || action === 'finish-pump', 'Unknown shortcut action.')
        const kind = action === 'wake' ? 'sleep' : action === 'finish-feed' ? 'feed' : 'pump'
        const current = active(kind)
        check(current, 'No matching timer is running.', 409)
        const patch: Record<string, unknown> = { ...current, running: false, end: current.start === now ? now + 1 : now }
        if (kind === 'pump' && amountMl !== undefined) {
          check(typeof amountMl === 'number', 'Enter the pumped amount in milliliters.')
          patch.amountMl = amountMl
        }
        save(me, patch, true)
        return `Stopped the ${kind} timer.`
      }
      save(me, entry, false)
      return reply
    })
    return { message, changed: true }
  }

  const push = createPush(db, lastCare, newbornSchedule, subject, transport)
  return {
    close() { push.close(); db.close() },
    isNew,
    invite,
    authenticate,
    runAction,
    lastCare,
    push,
    homeAssistant: {
      status() {
        const row = db.prepare('SELECT lastContact FROM home_assistant').get()
        return { active: !!row, lastContact: row?.lastContact ?? null }
      },
      rotate() {
        const token = secret()
        db.prepare('INSERT OR REPLACE INTO home_assistant(id,hash) VALUES(1,?)').run(hash(token))
        return { active: true, token }
      },
      revoke() {
        db.prepare('DELETE FROM home_assistant').run()
        return { active: false }
      },
      authenticate(digest: string) {
        const row = db.prepare('SELECT lastContact FROM home_assistant WHERE hash = ?').get(digest)
        if (!row) return
        const now = Date.now()
        if (Number(row.lastContact) < now - 60_000) db.prepare('UPDATE home_assistant SET lastContact = ?').run(now)
        return member(db.prepare('SELECT * FROM members WHERE owner').get()!)
      },
    },
    shortcutToken: {
      status(id: string) {
        return { active: !!db.prepare('SELECT shortcut FROM members WHERE id = ?').get(id)?.shortcut }
      },
      rotate(id: string) {
        const token = secret()
        db.prepare('UPDATE members SET shortcut = ? WHERE id = ?').run(hash(token), id)
        return { token }
      },
      revoke(id: string) {
        db.prepare('UPDATE members SET shortcut = NULL WHERE id = ?').run(id)
        return {}
      },
    },
    revision: () => Number(db.prepare('SELECT revision FROM household').get()?.revision ?? 0),
    recover() {
      const owner = db.prepare('SELECT id FROM members WHERE owner').get()
      check(owner, 'Finish setup using setup-code first.')
      return invite(String(owner.id), 15 * 60_000).code
    },
    setup(input: Record<string, unknown>) {
      const token = change(() => {
        check(isNew(), 'This server has already been set up.', 409)
        const expected = codeHash(readFileSync(setupPath, 'utf8'))
        check(timingSafeEqual(Buffer.from(codeHash(input.code)), Buffer.from(expected)), invalid, 403)
        db.prepare('INSERT INTO household(id,baby) VALUES(1,?)').run(JSON.stringify(babyProfile(input.baby)))
        return session(addMember(input.name, true))
      })
      rmSync(setupPath, { force: true })
      return token
    },
    join(input: Record<string, unknown>) {
      return change(() => {
        const row = db.prepare('DELETE FROM invites WHERE hash = ? AND expires > ? RETURNING member')
          .get(codeHash(input.code), Date.now())
        check(row, invalid, 403)
        if (row.member !== null) return session(String(row.member))
        return session(addMember(input.name, false))
      })
    },
    logout(digest: string) {
      db.prepare('DELETE FROM sessions WHERE hash = ?').run(digest)
    },
    revoke(id: string) {
      change(() => {
        const row = db.prepare('UPDATE members SET revoked = 1, shortcut = NULL WHERE id = ? AND NOT owner').run(id)
        check(row.changes, 'Caregiver not found.', 404)
        db.prepare('DELETE FROM sessions WHERE member = ?').run(id)
        db.prepare('DELETE FROM invites WHERE member = ?').run(id)
      })
    },
    profile(input: unknown) {
      change(() => db.prepare('UPDATE household SET baby = ?').run(JSON.stringify(babyProfile(input))))
    },
    setNewbornEnabled(enabled: unknown) {
      check(typeof enabled === 'boolean', 'Choose whether newborn mode is on.')
      change(() => setNewborn({ ...newborn(), enabled }))
    },
    state(me: Member, sessionDigest?: string): State {
      const household = db.prepare('SELECT * FROM household').get()!
      const entries = db.prepare(`SELECT ${fields} FROM entries WHERE body IS NOT NULL
        ORDER BY ${recentFirst}`).all().map(deserialize)
      const members = db.prepare('SELECT id,name,owner,revoked FROM members ORDER BY rowid').all().map(member)
      const pushEnabled = !!sessionDigest && push.hasDevice(sessionDigest)
      return {
        me, members, entries, pushEnabled,
        newborn: newborn(latestFeed(entries)),
        baby: JSON.parse(String(household.baby)),
        revision: Number(household.revision),
      }
    },
    save: (me: Member, input: Record<string, unknown>, update: boolean) => change(() => save(me, input, update)),
    importEntries(me: Member, input: Record<string, unknown>) {
      check(Array.isArray(input.entries) && input.entries.length > 0, 'Choose entries to import.')
      check(input.entries.length <= 5000, 'Import up to 5,000 entries per batch.')
      // Validate the entire incoming batch before acquiring the SQLite write lock.
      const validated: { entry: EntryInput, fp: string }[] = []
      let minStart = Infinity
      let maxStart = -Infinity
      for (const item of input.entries) {
        const raw = object(item)
        check(!raw.running, 'Imported entries cannot be running timers.')
        check(raw.photo == null, 'Imported entries cannot include photos.')
        check(raw.newbornEnabled === undefined && raw.nextFeed === undefined, 'Imported entries cannot change newborn mode.')
        const { entry } = validateEntry(raw, false)
        if (entry.start < minStart) minStart = entry.start
        if (entry.start > maxStart) maxStart = entry.start
        validated.push({ entry, fp: entryFingerprint(entry) })
      }
      return change(() => {
        const priorFeed = newestFeed()
        const effectiveNewborn = newborn(priorFeed)
        const hasId = db.prepare('SELECT 1 FROM entries WHERE id = ?')
        const fingerprints = new Set(
          db.prepare(`SELECT body FROM entries WHERE body IS NOT NULL
            AND json_extract(body,'$.start') BETWEEN ? AND ?`).all(minStart, maxStart)
            .map(r => entryFingerprint(JSON.parse(String(r.body))))
        )
        const batchIds = new Set<string>()
        const insert = db.prepare('INSERT INTO entries VALUES(?,?,?,?,1,NULL,?)')
        let imported = 0
        let skipped = 0
        for (const { entry, fp } of validated) {
          if (batchIds.has(entry.id) || hasId.get(entry.id) || fingerprints.has(fp)) {
            skipped++
            continue
          }
          const body = JSON.stringify(entry)
          insert.run(entry.id, body, me.id, me.id, hash(body + me.id))
          batchIds.add(entry.id)
          fingerprints.add(fp)
          imported++
        }
        // Preserve the pre-import newborn feeding schedule if an imported feed becomes the latest feed.
        if (imported > 0) {
          const afterFeed = newestFeed()
          if (afterFeed && afterFeed.id !== priorFeed?.id && !afterFeed.nextFeed && (effectiveNewborn.enabled || priorFeed?.nextFeed)) {
            afterFeed.nextFeed = feedTiming(effectiveNewborn)
            db.prepare('UPDATE entries SET body = ? WHERE id = ?').run(JSON.stringify(afterFeed), afterFeed.id)
            setNewborn(effectiveNewborn)
          }
        }
        return { imported, skipped }
      })
    },
    remove(id: string, version: unknown) {
      check(typeof version === 'number' && Number.isSafeInteger(version), 'Missing entry version.')
      change(() => {
        // Keep a tombstone so a delayed retry cannot bring a deleted entry back.
        const row = db.prepare(`UPDATE entries SET body = NULL, photo = NULL, version = version + 1
          WHERE id = ? AND version = ? AND body IS NOT NULL`).run(id, version)
        check(row.changes, 'This entry was changed or removed. Refresh before deleting.', 409)
      })
    },
    photo(id: string) {
      const image = db.prepare('SELECT photo FROM entries WHERE id = ?').get(id)?.photo
      check(image instanceof Uint8Array, 'Photo not found.', 404)
      return image
    }
  }
}
