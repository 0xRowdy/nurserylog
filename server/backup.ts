import { DatabaseSync } from 'node:sqlite'
import { mkdirSync, readdirSync, renameSync, rmSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { randomUUID } from 'node:crypto'

export function snapshot(data: string, now = Date.now()) {
  const dir = join(data, 'backups')
  mkdirSync(dir, {mode: 0o700, recursive: true})
  const date = new Date(now).toISOString().slice(0, 10)
  const temp = join(dir, randomUUID() + '.tmp')
  const db = new DatabaseSync(join(data, 'openbabybuddy.sqlite'), {readOnly:true})
  try {
    if (!db.prepare('SELECT id FROM household').get()) return
    db.prepare('VACUUM INTO ?').run(temp)
    const copy = new DatabaseSync(temp)
    try {
      copy.exec('PRAGMA journal_mode=DELETE; PRAGMA secure_delete=ON; DELETE FROM sessions; DELETE FROM invites; UPDATE members SET shortcut=NULL;')
      if (copy.prepare('PRAGMA integrity_check').get()?.integrity_check !== 'ok') throw new Error('Backup verification failed')
    } finally {copy.close()}
    renameSync(temp, join(dir, date + '.sqlite'))
    const cutoff = new Date(now - 6 * 86400_000).toISOString().slice(0, 10)
    for (const name of readdirSync(dir)) {
      if (/^\d{4}-\d\d-\d\d\.sqlite$/.test(name) && name.slice(0,10) < cutoff) rmSync(join(dir, name))
    }
  } finally {
    db.close()
    rmSync(temp, {force:true})
  }
}

if (import.meta.main) {
  process.umask(0o077)
  snapshot(resolve(process.env.DATA_DIR || 'data'))
}
