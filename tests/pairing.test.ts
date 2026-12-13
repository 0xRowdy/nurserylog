import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdtempSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import test from 'node:test'
import encodeQR from 'qr'
import { openStore } from '../server/store.ts'
import { pairingLink, readPairing } from '../shared/pairing.ts'

const origin = 'https://family.example:9443'
const code = 'ABCD-EFGH-JKLM-NP23'

test('pairing links keep credentials in fragments and accept older invites', () => {
  for (const kind of ['setup', 'device', 'caregiver', 'join'] as const) {
    const link = pairingLink(origin, {kind, code})
    assert.equal(link.split('#')[0], origin + '/')
    assert.deepEqual(readPairing(link, origin), {kind, code})
  }
  assert.deepEqual(readPairing(origin + '/#join=' + code, origin), {kind:'join', code})
})

test('the scanner rejects foreign, malformed or ambiguous links', () => {
  for (const value of [
    'https://other.example', 'https://family.example', 'http://family.example:9443',
    origin + '@other.example', origin + '/login', origin + '/?other=',
  ]) assert.equal(readPairing(value + '/#join=' + code, origin), undefined)
  for (const value of ['setup=x', 'join=' + code + '&join=' + code, 'setup=' + code + '&as=device',
    'join=' + code + '&as=owner', 'log=feed', 'demo', 'join=' + code + ' ']) {
    assert.equal(readPairing(origin + '/#' + value, origin), undefined)
  }
})

test('private terminal pairing uses the configured origin and cannot reprint a claimed setup QR', t => {
  const dir = mkdtempSync(join(tmpdir(), 'obb-terminal-'))
  t.after(() => rmSync(dir, {recursive:true, force:true}))
  const run = (command = 'pair') => spawnSync(process.execPath, ['server/index.ts', command], {
    env: {...process.env, DATA_DIR:dir, PUBLIC_ORIGIN:origin}, encoding:'utf8'
  })
  assert.equal(run().status, 1)
  const store = openStore(dir)
  t.after(() => store.close())
  const secret = readFileSync(join(dir, 'setup-code'), 'utf8').trim()
  const output = run()
  assert.equal(output.status, 0)
  assert.ok(output.stdout.includes('Backup code: ' + secret))
  assert.ok(output.stdout.replaceAll(/\x1b\[[0-9;]*m/g, '').includes(encodeQR(origin + '/#setup=' + secret, 'ascii', {border:4})))
  store.setup({code:secret, name:'Alex', baby:{name:'Sam', birthDate:'2025-01-01', units:'metric'}})
  const after = run()
  assert.equal(after.status, 1)
  assert.equal(after.stdout, '')
  assert.match(after.stderr, /Already set up/)
  const recovery = run('recover')
  const token = recovery.stdout.match(/Backup code: (\S+)/)?.[1]
  assert.ok(token)
  assert.match(recovery.stdout, /15 minutes/)
  store.join({code:token})
  assert.throws(() => store.join({code:token}), /already used/)
})
