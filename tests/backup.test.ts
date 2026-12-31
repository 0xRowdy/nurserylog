import test from 'node:test'
import { strict as assert } from 'node:assert'
import { createReadStream, existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { tmpdir } from 'node:os'
import { randomUUID } from 'node:crypto'
import { Readable } from 'node:stream'
import { DatabaseSync } from 'node:sqlite'
import { nextBackupAt, parseBackupConfig, readBackupStatus, restore, snapshot } from '../server/backup.ts'
import { hash, openStore } from '../server/store.ts'

test('upgrading a pre-newborn journal keeps sign-ins and restoring it keeps the feed schedule', async t => {
  const dir = mkdtempSync(join(tmpdir(),'nl-upgrade-'))
  t.after(() => rmSync(dir,{recursive:true,force:true}))
  const old = openStore(dir)
  const owner = hash(old.setup({code:readFileSync(join(dir,'setup-code'),'utf8'), name:'Jae',
    baby:{name:'Robin', units:'metric', birthDate:'2025-01-01'}}))
  const other = hash(old.join({code:old.invite(null).code,name:'Alex'}))
  const feed = {id:randomUUID(),kind:'feed',method:'bottle',amountMl:60,start:Date.now()}
  old.save(old.authenticate(owner)!,feed,false)
  old.close()
  // Recreate the schema before Home Assistant, Web Push and newborn mode.
  const db = new DatabaseSync(join(dir,'nurserylog.sqlite'))
  try {
    db.exec(`DROP TABLE home_assistant; DROP TABLE push_devices; DROP TABLE push_keys;
      DROP TABLE newborn_mode; DROP INDEX recent_activity;`)
  } finally { db.close() }

  const upgraded = openStore(dir)
  const target = join(dir,'restored')
  const nextFeed = {from:'end',minutes:135}
  try {
    const state = upgraded.state(upgraded.authenticate(other)!)
    assert.deepEqual(state.newborn,{enabled:false,from:'start',minutes:120})
    assert.equal(state.entries[0].id,feed.id)
    upgraded.save(upgraded.authenticate(owner)!,{...feed,version:1,newbornEnabled:true,nextFeed},true)
    await restore(target,createReadStream(snapshot(dir)!))
  } finally { upgraded.close() }

  const restored = openStore(target)
  try {
    for (const session of [owner,other]) assert.equal(restored.authenticate(session),undefined)
    const session = restored.join({code:restored.recover()})
    const state = restored.state(restored.authenticate(hash(session))!)
    assert.deepEqual(state.newborn,{enabled:true,...nextFeed})
    assert.equal(state.entries[0].id,feed.id)
  } finally { restored.close() }
})

test('snapshots preserve the live journal, strip credentials and rotate after seven days', () => {
  const dir = mkdtempSync(join(tmpdir(),'nl-backup-'))
  const backups = join(dir,'backups')
  const store = openStore(dir)
  try {
    snapshot(dir)
    assert.deepEqual(readdirSync(backups), [])
    const cookie = store.setup({code:readFileSync(join(dir,'setup-code'),'utf8'), name:'Test', baby:{name:'Baby', units:'metric', birthDate:'2025-01-01'}})
    const owner = store.authenticate(hash(cookie))!
    store.invite(owner.id)
    const token = store.shortcutToken.rotate(owner.id)
    store.homeAssistant.rotate()
    store.push.settings(hash(cookie))
    store.save(owner,{id:randomUUID(), kind:'note',start:Date.now(),note:'Test entry'},false)
    for (let i=1; i<=8; i++) snapshot(dir,Date.UTC(2026,0,i))
    assert.equal(readdirSync(backups).length,7)
    assert.ok(!readdirSync(backups).includes('2026-01-01.sqlite'))
    const copy = new DatabaseSync(join(backups,'2026-01-08.sqlite'),{readOnly:true})
    try {
      for (const table of ['invites','sessions']) assert.equal(copy.prepare('SELECT 1 FROM ' + table).get(), undefined)
      for (const table of ['push_keys','push_devices','home_assistant']) {
        assert.equal(copy.prepare('SELECT 1 FROM sqlite_schema WHERE name=?').get(table), undefined)
      }
      assert.equal(copy.prepare('SELECT shortcut FROM members').get()?.shortcut, null)
      assert.equal(copy.prepare("SELECT json_extract(body,'$.note') AS text FROM entries").get()?.text,'Test entry')
    } finally { copy.close() }
    assert.ok(store.authenticate(hash(cookie)))
    assert.ok('token' in token && token.token && store.authenticate(hash(token.token),true))
  } finally { store.close();rmSync(dir,{recursive:true,force:true}) }
})

test('restore verifies a journal, removes credentials and never overwrites data', async t => {
  const dir = mkdtempSync(join(tmpdir(), 'nl-restore-'))
  t.after(() => rmSync(dir, {recursive:true, force:true}))
  const target = join(dir, 'restored')
  const store = openStore(dir)
  const owner = store.setup({code:readFileSync(join(dir,'setup-code'),'utf8'), name:'Jae',
    baby:{name:'Robin', units:'metric', birthDate:'2025-01-01'}})
  const {code} = store.invite(null)
  store.homeAssistant.rotate()
  const {publicKey} = store.push.settings(hash(owner))
  store.close()
  const copy = readFileSync(join(dir,'nurserylog.sqlite'))
  await assert.rejects(restore(target, Readable.from('invalid')))
  assert.deepEqual(readdirSync(target), [])
  await restore(target, Readable.from(copy))
  await assert.rejects(restore(target, Readable.from(copy)), /empty/)
  const restored = openStore(target)
  try {
    assert.equal(restored.homeAssistant.status().active, false)
    assert.notEqual(restored.push.settings(hash(owner)).publicKey, publicKey)
    assert.equal(restored.authenticate(hash(owner)), undefined)
    assert.throws(() => restored.join({code, name:'Avery'}), /incorrect/)
    const session = restored.join({code:restored.recover()})
    assert.equal(restored.state(restored.authenticate(hash(session))!).baby.name, 'Robin')
  } finally {restored.close()}
})

test('backup config validates schedule, retention and destination bounds', () => {
  assert.deepEqual(parseBackupConfig(), { backupDir: undefined, schedule: '03:10', retentionDays: 7 })
  assert.deepEqual(parseBackupConfig({ backupTime: 'off', backupRetentionDays: '30' }), {
    backupDir: undefined, schedule: null, retentionDays: 30
  })
  assert.equal(parseBackupConfig({ backupTime: '00:05' }).schedule, '00:05')
  for (const bad of ['25:00', '3:10', '03:60', 'nightly']) {
    assert.throws(() => parseBackupConfig({ backupTime: bad }), /BACKUP_TIME/)
  }
  for (const bad of ['0', '-1', '366', '7.5', 'week']) {
    assert.throws(() => parseBackupConfig({ backupRetentionDays: bad }), /BACKUP_RETENTION_DAYS/)
  }
  assert.throws(() => parseBackupConfig({ dataDir: '/tmp/data', backupDir: '/tmp/data' }), /DATA_DIR/)
  assert.throws(() => parseBackupConfig({ backupDir: '/app/dist/sub', publicRoot: '/app/dist' }), /dist/)

  const morning = new Date(2026, 5, 10, 2, 0, 0, 0).getTime()
  const sameDay = new Date(nextBackupAt('03:10', morning))
  assert.equal(sameDay.getDate(), 10)
  assert.equal(sameDay.getHours(), 3)
  assert.equal(sameDay.getMinutes(), 10)

  const later = new Date(2026, 5, 10, 3, 10, 0, 0).getTime()
  const nextDay = new Date(nextBackupAt('03:10', later))
  assert.equal(nextDay.getDate(), 11)
  assert.equal(nextDay.getHours(), 3)
  assert.equal(nextDay.getMinutes(), 10)
})

test('custom backupDir stages locally, preserves feeds and photos, rotates cleanly and fails loudly when unmounted', async t => {
  const root = mkdtempSync(join(tmpdir(), 'nl-nas-'))
  t.after(() => rmSync(root, { recursive: true, force: true }))
  const dataDir = join(root, 'data')
  const nasDir = join(root, 'nas')
  const restoredDir = join(root, 'restored')
  mkdirSync(nasDir, { mode: 0o700 })

  const photoBytes = Buffer.from('/9j/4AAQSkZJRgABAgAAAQABAAD//gAQTGF2YzYzLjI0LjEwMAD/2wBDAAgEBAQEBAUFBQUFBQYGBgYGBgYGBgYGBgYHBwcICAgHBwcGBgcHCAgICAkJCQgICAgJCQoKCgwMCwsODg4RERT/xABLAAEBAAAAAAAAAAAAAAAAAAAABwEBAAAAAAAAAAAAAAAAAAAAABABAAAAAAAAAAAAAAAAAAAAABEBAAAAAAAAAAAAAAAAAAAAAP/AABEIAAQABAMBIgACEQADEQD/2gAMAwEAAhEDEQA/AL+AD//Z', 'base64')
  const store = openStore(dataDir)
  const feedId = randomUUID()
  const milestoneId = randomUUID()
  try {
    const cookie = store.setup({
      code: readFileSync(join(dataDir, 'setup-code'), 'utf8'),
      name: 'Avery',
      baby: { name: 'Robin', units: 'metric', birthDate: '2025-06-20' },
    })
    const owner = store.authenticate(hash(cookie))!
    store.save(owner, { id: feedId, kind: 'feed', method: 'bottle', amountMl: 90, start: Date.now() - 1000 }, false)
    store.save(owner, {
      id: milestoneId, kind: 'milestone', title: 'First laugh', start: Date.now(),
      photo: 'data:image/jpeg;base64,' + photoBytes.toString('base64'),
    }, false)

    for (let day = 1; day <= 5; day++) {
      snapshot(dataDir, { backupDir: nasDir, retentionDays: 3, now: Date.UTC(2026, 2, day, 3, 10) })
    }
    const files = readdirSync(nasDir).sort()
    assert.deepEqual(files, ['2026-03-03.sqlite', '2026-03-04.sqlite', '2026-03-05.sqlite'])
    assert.equal(readdirSync(dataDir).some(name => name.endsWith('.tmp')), false)
    assert.equal(existsSync(join(dataDir, 'backups')), false)

    const okStatus = readBackupStatus(dataDir, { backupDir: nasDir, schedule: '03:10', retentionDays: 3 })
    assert.equal(okStatus.configured, true)
    assert.equal(okStatus.destinationReady, true)
    assert.equal(okStatus.snapshotCount, 3)
    assert.equal(okStatus.lastSuccessAt, Date.UTC(2026, 2, 5, 3, 10))
    assert.equal(okStatus.lastError, null)
    assert.ok((okStatus.lastSizeBytes ?? 0) > 0)

    await restore(restoredDir, createReadStream(join(nasDir, '2026-03-05.sqlite')))

    // Unmounted NAS must fail loudly without auto-creating the directory and keep lastSuccessAt intact.
    const unmounted = join(root, 'missing-mount', 'nurserylog')
    assert.throws(
      () => snapshot(dataDir, { backupDir: unmounted, retentionDays: 3, now: Date.UTC(2026, 2, 6, 3, 10) }),
      /not found/i
    )
    assert.equal(existsSync(join(root, 'missing-mount')), false)
    const failedStatus = readBackupStatus(dataDir, { backupDir: unmounted, schedule: '03:10', retentionDays: 3 })
    assert.equal(failedStatus.destinationReady, false)
    assert.equal(failedStatus.lastSuccessAt, Date.UTC(2026, 2, 5, 3, 10))
    assert.equal(failedStatus.lastFailureAt, Date.UTC(2026, 2, 6, 3, 10))
    assert.match(failedStatus.lastError ?? '', /not found/i)
    assert.equal(failedStatus.lastError?.includes(root), false)
  } finally {
    store.close()
  }

  const restored = openStore(restoredDir)
  try {
    const session = restored.join({ code: restored.recover() })
    const state = restored.state(restored.authenticate(hash(session))!)
    assert.ok(state.entries.some(e => e.id === feedId))
    assert.ok(state.entries.some(e => e.id === milestoneId && e.hasPhoto))
    assert.deepEqual(Buffer.from(restored.photo(milestoneId)), photoBytes)
  } finally {
    restored.close()
  }
})
