import test from 'node:test'
import { strict as assert } from 'node:assert'
import { mkdtempSync, readFileSync, readdirSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { tmpdir } from 'node:os'
import { randomUUID } from 'node:crypto'
import { DatabaseSync } from 'node:sqlite'
import { snapshot } from '../server/backup.ts'
import { hash, openStore } from '../server/store.ts'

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
    const token = store.token(owner.id,'POST')
    store.save(owner,{id:randomUUID(), kind:'note',start:Date.now(),note:'Test entry'},false)
    for (let i=1; i<=8; i++) snapshot(dir,Date.UTC(2026,0,i))
    assert.equal(readdirSync(backups).length,7)
    assert.ok(!readdirSync(backups).includes('2026-01-01.sqlite'))
    const copy = new DatabaseSync(join(backups,'2026-01-08.sqlite'),{readOnly:true})
    try {
      for (const table of ['invites','sessions']) assert.equal(copy.prepare('SELECT 1 FROM ' + table).get(), undefined)
      assert.equal(copy.prepare('SELECT shortcut FROM members').get()?.shortcut, null)
      assert.equal(copy.prepare("SELECT json_extract(body,'$.note') AS text FROM entries").get()?.text,'Test entry')
    } finally { copy.close() }
    assert.ok(store.authenticate(hash(cookie)))
    assert.ok('token' in token && token.token && store.authenticate(hash(token.token),true))
  } finally { store.close();rmSync(dir,{recursive:true,force:true}) }
})
