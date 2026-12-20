import test from 'node:test'
import { strict as assert } from 'node:assert'
import { createReadStream, mkdtempSync, readFileSync, readdirSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { tmpdir } from 'node:os'
import { randomUUID } from 'node:crypto'
import { Readable } from 'node:stream'
import { DatabaseSync } from 'node:sqlite'
import { restore, snapshot } from '../server/backup.ts'
import { hash, openStore } from '../server/store.ts'

test('upgrading a pre-newborn journal keeps sign-ins and restoring it keeps the feed schedule', async t => {
  const dir = mkdtempSync(join(tmpdir(),'obb-upgrade-'))
  t.after(() => rmSync(dir,{recursive:true,force:true}))
  const old = openStore(dir)
  const owner = hash(old.setup({code:readFileSync(join(dir,'setup-code'),'utf8'), name:'Jae',
    baby:{name:'Robin', units:'metric', birthDate:'2025-01-01'}}))
  const other = hash(old.join({code:old.invite(null).code,name:'Alex'}))
  const feed = {id:randomUUID(),kind:'feed',method:'bottle',amountMl:60,start:Date.now()}
  old.save(old.authenticate(owner)!,feed,false)
  old.close()
  // Recreate the schema before Home Assistant, Web Push and newborn mode.
  const db = new DatabaseSync(join(dir,'openbabybuddy.sqlite'))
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
  const dir = mkdtempSync(join(tmpdir(),'obb-backup-'))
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
  const dir = mkdtempSync(join(tmpdir(), 'obb-restore-'))
  t.after(() => rmSync(dir, {recursive:true, force:true}))
  const target = join(dir, 'restored')
  const store = openStore(dir)
  const owner = store.setup({code:readFileSync(join(dir,'setup-code'),'utf8'), name:'Jae',
    baby:{name:'Robin', units:'metric', birthDate:'2025-01-01'}})
  const {code} = store.invite(null)
  store.homeAssistant.rotate()
  const {publicKey} = store.push.settings(hash(owner))
  store.close()
  const copy = readFileSync(join(dir,'openbabybuddy.sqlite'))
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
