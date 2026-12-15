import { DatabaseSync } from 'node:sqlite'
import { createWriteStream, linkSync, mkdirSync, readdirSync, renameSync, rmSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { randomUUID } from 'node:crypto'
import { pipeline } from 'node:stream/promises'
import type { Readable } from 'node:stream'

function sanitize(file: string) {
  const copy = new DatabaseSync(file)
  try {
    if (!copy.prepare('SELECT id FROM household').get()) throw new Error('No family in this snapshot.')
    copy.exec(`PRAGMA journal_mode=DELETE; PRAGMA secure_delete=ON;
      DROP TABLE IF EXISTS home_assistant;
      DROP TABLE IF EXISTS push_devices;
      DROP TABLE IF EXISTS push_keys;
      DELETE FROM sessions; DELETE FROM invites; UPDATE members SET shortcut=NULL;`)
    if (copy.prepare('PRAGMA integrity_check').get()?.integrity_check !== 'ok') throw new Error('Backup verification failed')
  } finally {copy.close()}
}

export function snapshot(data: string, now = Date.now()) {
  const dir = join(data, 'backups')
  mkdirSync(dir, {mode: 0o700, recursive: true})
  const date = new Date(now).toISOString().slice(0, 10)
  const temp = join(dir, randomUUID() + '.tmp')
  const db = new DatabaseSync(join(data, 'openbabybuddy.sqlite'), {readOnly:true})
  try {
    if (!db.prepare('SELECT id FROM household').get()) return
    db.prepare('VACUUM INTO ?').run(temp)
    sanitize(temp)
    renameSync(temp, join(dir, date + '.sqlite'))
    const cutoff = new Date(now - 6 * 86400_000).toISOString().slice(0, 10)
    for (const name of readdirSync(dir)) {
      if (/^\d{4}-\d\d-\d\d\.sqlite$/.test(name) && name.slice(0,10) < cutoff) rmSync(join(dir, name))
    }
    return join(dir, date + '.sqlite')
  } finally {
    db.close()
    rmSync(temp, {force:true})
  }
}

export async function restore(data: string, input: Readable) {
  mkdirSync(data, {mode:0o700, recursive:true})
  if (readdirSync(data).length) throw new Error('Restore requires a new, empty data directory.')
  const temp = join(data, randomUUID() + '.tmp')
  try {
    await pipeline(input, createWriteStream(temp, {flags:'wx', mode:0o600}))
    sanitize(temp)
    // Publish atomically, without replacing a journal created in the meantime.
    linkSync(temp, join(data, 'openbabybuddy.sqlite'))
  } finally {
    rmSync(temp, {force:true})
  }
}

if (import.meta.main) {
  process.umask(0o077)
  const dir = resolve(process.env.DATA_DIR || 'data')
  if (process.argv[2] === 'restore') await restore(dir, process.stdin)
  else {
    const file = snapshot(dir)
    if (file) console.log(file)
  }
}
