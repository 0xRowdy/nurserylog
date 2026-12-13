import { test as base } from '@playwright/test'
import { execFileSync, spawn } from 'node:child_process'
import { once } from 'node:events'
import { mkdtemp, readFile, rm } from 'node:fs/promises'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const host = '127.0.0.1'

async function freePort() {
  const probe = createServer()
  probe.listen(0, host)
  await once(probe, 'listening')
  const address = probe.address()
  probe.close()
  await once(probe, 'close')
  if (!address || typeof address === 'string') throw new Error('No loopback port available')
  return String(address.port)
}

export const test = base.extend<{ familyServer: { origin: string, code: string, qr: (command: 'pair' | 'recover') => Buffer } }>({
  familyServer: async ({}, use) => {
    const port = await freePort()
    const dir = await mkdtemp(join(tmpdir(), 'openbabybuddy-e2e-'))
    const server = spawn(process.execPath, ['tests/e2e/server.ts'], {
      env: { ...process.env, HOST: host, PORT: port, DATA_DIR: dir, PUBLIC_ORIGIN: '' },
      stdio: ['ignore', 'pipe', 'inherit']
    })
    try {
      const [line] = await once(server.stdout, 'data', { signal: AbortSignal.timeout(10_000) })
      if (!String(line).includes(`listening on ${host}:${port}`)) throw new Error('Server startup failed')
      const code = (await readFile(join(dir, 'setup-code'), 'utf8')).trim()
      const origin = `http://${host}:${port}`
      const qr = (command: 'pair' | 'recover') => execFileSync(process.execPath, ['server/index.ts', command, '--image'], {
        env: { ...process.env, DATA_DIR: dir, PUBLIC_ORIGIN: origin }
      })
      await use({ origin, code, qr })
    } finally {
      if (server.exitCode === null && server.signalCode === null) {
        const exit = once(server, 'exit')
        server.kill('SIGTERM')
        await exit
      }
      await rm(dir, { recursive: true, force: true })
    }
  },
  baseURL: async ({ familyServer }, use) => use(familyServer.origin)
})

export { expect } from '@playwright/test'
