import { createServer } from 'node:http'
import type { IncomingMessage, ServerResponse } from 'node:http'
import { createReadStream, existsSync, readFileSync, rmSync } from 'node:fs'
import { realpath, stat } from 'node:fs/promises'
import { extname, resolve, sep } from 'node:path'
import { pipeline } from 'node:stream/promises'
import { BackupError, createBackupManager, parseBackupConfig } from './backup.ts'
import { hash, openStore, sessionSeconds } from './store.ts'
import { ApiError, check, object } from './validate.ts'
import { pairingLink } from '../shared/pairing.ts'
import type { PushTransport } from './push.ts'

const staticTypes: Record<string, string> = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8',
  '.svg': 'image/svg+xml', '.png': 'image/png', '.jpeg': 'image/jpeg', '.jpg': 'image/jpeg', '.webp': 'image/webp',
  '.woff2': 'font/woff2', '.ico': 'image/x-icon', '.webmanifest': 'application/manifest+json',
  '.json': 'application/json', '.shortcut': 'application/octet-stream', '.zip': 'application/zip'
}
const root = resolve(import.meta.dirname, '../dist')
async function serveAsset(req: IncomingMessage, res: ServerResponse, path: string) {
  check(req.method === 'GET' || req.method === 'HEAD', 'Method not allowed.', 405)
  const file = resolve(root, path === '/' ? 'index.html' : path.slice(1))
  const type = staticTypes[extname(file)]
  check(type && !path.includes('/.') && file.startsWith(root + sep) && !path.includes('\0'), 'Not found.', 404)
  const target = await realpath(file).catch(() => null)
  check(target?.startsWith(root + sep), 'Not found.', 404)
  const info = await stat(file)
  check(info.isFile(), 'Not found.', 404)
  res.setHeader('Content-Type', type)
  res.setHeader('Content-Length', info.size)
  res.setHeader('Cache-Control', path.startsWith('/assets/') ? 'public, max-age=31536000, immutable' : 'no-cache')
  if (extname(file) === '.shortcut') res.setHeader('Content-Disposition', 'attachment; filename="Baby Care.shortcut"')
  if (req.method === 'HEAD') return res.end()
  await pipeline(createReadStream(file), res)
}

async function readBody(req: IncomingMessage, endpoint: string) {
  const max = endpoint === 'entries/import' ? 8_000_000 : /^entries(?:\/[^/]+)?$/.test(endpoint) ? 4400_000 : 32_768
  const length = Number(req.headers['content-length'] ?? 0)
  check(length <= max, 'Request too large.', 413)
  if (!length && !req.headers['transfer-encoding']) return {}
  check(/^application\/json(?:\s*;|$)/i.test(req.headers['content-type'] ?? ''), 'Expected JSON.', 415)
  const chunks: Buffer[] = []
  let bytes = 0
  for await (const chunk of req) {
    bytes += chunk.length
    check(bytes <= max, 'Request too large.', 413)
    chunks.push(chunk)
  }
  let body: unknown
  try {
    body = JSON.parse(Buffer.concat(chunks).toString())
  } catch {
    throw new ApiError(400, 'Invalid JSON.')
  }
  return object(body)
}

function response(res: ServerResponse, data: unknown, status = 200, plain = false) {
  res.writeHead(status, { 'Content-Type': plain ? 'text/plain; charset=utf-8' : 'application/json; charset=utf-8' })
  res.end(plain ? String(data) : JSON.stringify(data))
}

function parseOrigin(publicOrigin?: string) {
  const origin = publicOrigin ? new URL(publicOrigin).origin : undefined
  if (publicOrigin && (!/^https?:\/\//.test(publicOrigin) || origin !== publicOrigin.replace(/\/$/, ''))) {
    throw new Error('PUBLIC_ORIGIN must be the exact http(s) origin without a path.')
  }
  return origin
}

function pushSubject(origin?: string, subject?: string) {
  if (!subject) return origin
  const url = URL.parse(subject)
  if (url && !/\s/.test(subject) && !url.username && !url.password) {
    if (/^https:\/\/[^/]/i.test(subject) && url.hostname) return subject
    if (url.protocol === 'mailto:' && /^[^@/]+@[^@/]+$/.test(url.pathname)) return subject
  }
  throw new Error('VAPID_SUBJECT must be a mailto: address or an HTTPS contact URL.')
}

type Options = {
  dataDir: string
  publicOrigin?: string
  vapidSubject?: string
  pushTransport?: PushTransport
  backupDir?: string
  backupTime?: string
  backupRetentionDays?: string | number
}
export function createApp({
  dataDir, publicOrigin, vapidSubject, pushTransport, backupDir, backupTime, backupRetentionDays
}: Options) {
  if (resolve(dataDir) === root || resolve(dataDir).startsWith(root + sep)) {
    throw new Error('Keep DATA_DIR outside the public dist directory.')
  }
  const origin = parseOrigin(publicOrigin)
  const subject = pushSubject(origin, vapidSubject)
  const backupConfig = parseBackupConfig({ dataDir, backupDir, backupTime, backupRetentionDays, publicRoot: root })
  const secure = origin?.startsWith('https://')
  const sessionPath = '/api/nl/'
  const sessionName = secure ? '__Secure-nl' : 'nl-local'
  const sessionCookie = (value: string) =>
    `${sessionName}=${value}; Path=${sessionPath}; HttpOnly; SameSite=Strict; Max-Age=${value ? sessionSeconds : 0}${secure ? '; Secure' : ''}`
  const store = openStore(dataDir, subject, pushTransport)
  const backups = createBackupManager(dataDir, backupConfig)
  const streams = new Map<ServerResponse, string>()
  let revision = store.revision()

  function broadcast(actor?: string) {
    const previous = revision
    revision = store.revision()
    if (actor && previous !== revision) store.push.updates(actor)
    for (const [res, digest] of streams) {
      res.write(`data: ${revision}\n\n`)
      if (!store.authenticate(digest)) res.end()
    }
  }

  const attempts = new Map<string, { count: number, until: number }>()
  function limit(key: string, max: number) {
    const now = Date.now()
    const record = attempts.get(key)
    if (record && record.until > now) {
      check(++record.count <= max, 'Too many requests. Try again in a minute.', 429)
    } else attempts.set(key, { count: 1, until: now + 60_000 })
  }
  const heartbeat = setInterval(() => {
    for (const [key, record] of attempts) if (record.until <= Date.now()) attempts.delete(key)
    for (const [res, digest] of streams) {
      if (store.authenticate(digest)) res.write(': keepalive\n\n')
      else res.end()
    }
  }, 20_000).unref()
  const reminders = setInterval(() => store.push.reminders(), 5_000).unref()

  const server = createServer(async (req, res) => {
    res.setHeader('Cache-Control', 'private, no-store')
    res.setHeader('X-Content-Type-Options', 'nosniff')
    res.setHeader('X-Frame-Options', 'DENY')
    res.setHeader('Referrer-Policy', 'no-referrer')
    res.setHeader('Cross-Origin-Resource-Policy', 'same-origin')
    res.setHeader('Permissions-Policy', 'geolocation=(), microphone=(), camera=(self)')
    res.setHeader('Content-Security-Policy', "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
    let plain = false
    try {
      const { method, headers } = req
      const host = headers.host ?? ''
      check(origin || /^(?:localhost|127\.0\.0\.1|\[::1\])(?::\d+)?$/i.test(host), 'Set PUBLIC_ORIGIN for remote access.', 403)
      let path: string
      try {
        path = decodeURIComponent((req.url ?? '').split('?')[0]!)
      } catch {
        throw new ApiError(400, 'Invalid request path.')
      }
      check(path.startsWith('/') && !path.includes('..') && !path.includes('\\'), 'Invalid request path.')
      if (!path.startsWith('/api/')) return await serveAsset(req, res, path)
      const isShortcut = path === '/api/shortcut' && method === 'POST'
      const home = path === '/api/home-assistant' && (method === 'GET' || method === 'POST')
      plain = isShortcut && !!headers.accept?.includes('text/plain')
      const expected = origin ?? `http://${host}`
      const write = method !== 'GET' && method !== 'HEAD'
      if (headers.origin !== undefined || (write && !isShortcut && !home)) {
        check(headers.origin === expected, 'Request origin does not match this server.', 403)
      }
      if (method === 'GET' && path === '/api/status') return response(res, { setup: store.isNew() })
      check(path.startsWith(sessionPath) || isShortcut || home, 'Not found.', 404)
      const endpoint = path.slice(sessionPath.length)
      const ip = req.socket.remoteAddress ?? ''
      const pairing = endpoint === 'setup' || endpoint === 'join'
      if (home) limit(ip + 'home', 90)
      else if (pairing || isShortcut) limit(ip + (isShortcut ? 'shortcut' : 'pairing'), isShortcut ? 90 : 20)
      else if (write) limit(ip + 'write', 180)
      if (method === 'POST' && pairing) {
        const input = await readBody(req, endpoint)
        const token = endpoint === 'setup' ? store.setup(input) : store.join(input)
        res.setHeader('Set-Cookie', sessionCookie(token))
        broadcast()
        return response(res, { ok: true })
      }
      if (isShortcut || home) {
        const token = headers.authorization?.match(/^Bearer ([\w-]+)$/i)?.[1]
        const me = token && (home ? store.homeAssistant.authenticate(hash(token)) : store.authenticate(hash(token), true))
        check(me, home ? 'Check your Home Assistant token.' : 'Check your shortcut token.', 401)
        const input = write ? await readBody(req, endpoint) : {}
        if (home && !write) {
          return response(res, {
            feed: store.lastCare('feed'), diaper: store.lastCare('diaper'),
            sleep: store.lastCare('sleep'), pump: store.lastCare('pump')
          })
        }
        const { message, changed } = store.runAction(me, home ? 'home-assistant' : 'shortcut', input)
        if (changed) broadcast(me.id)
        return response(res, plain ? message : { message }, 200, plain)
      }
      const cookie = headers.cookie?.split(/;\s*/).find(item => item.startsWith(sessionName + '='))
      const digest = hash(cookie?.slice(sessionName.length + 1) ?? '')
      const me = store.authenticate(digest)
      check(me, 'Pair this device to view your family journal.', 401)
      const input = write ? await readBody(req, endpoint) : {}
      if (endpoint === 'state' && method === 'GET') return response(res, store.state(me, digest))
      if (endpoint === 'stream' && method === 'GET') {
        res.writeHead(200, { 'Content-Type': 'text/event-stream', 'X-Accel-Buffering': 'no' })
        res.write(`data: ${revision}\n\n`)
        streams.set(res, digest)
        res.once('close', () => streams.delete(res))
        return
      }
      if (endpoint === 'invites' && method === 'POST') {
        check(typeof input.device === 'boolean', 'Choose a device or caregiver invitation.')
        check(me.owner || input.device, 'Only the owner can invite another caregiver.', 403)
        return response(res, store.invite(input.device ? me.id : null))
      }
      if (endpoint === 'shortcut-token') {
        if (method === 'GET') return response(res, store.shortcutToken.status(me.id))
        if (method === 'POST') return response(res, store.shortcutToken.rotate(me.id))
        if (method === 'DELETE') return response(res, store.shortcutToken.revoke(me.id))
      }
      if (endpoint === 'home-assistant' && (method === 'GET' || method === 'POST' || method === 'DELETE')) {
        check(me.owner, 'Only the owner can connect Home Assistant.', 403)
        if (method === 'GET') return response(res, store.homeAssistant.status())
        if (method === 'POST') return response(res, store.homeAssistant.rotate())
        return response(res, store.homeAssistant.revoke())
      }
      if (endpoint === 'backups' && (method === 'GET' || method === 'POST')) {
        check(me.owner, 'Only the owner can manage backups.', 403)
        if (method === 'GET') return response(res, backups.status())
        limit(digest + 'backup', 5)
        try {
          return response(res, await backups.runNow())
        } catch (error) {
          if (error instanceof BackupError) throw new ApiError(error.code === 'BUSY' ? 409 : 502, error.message)
          throw error
        }
      }
      if (endpoint === 'backups/download' && method === 'GET') {
        check(me.owner, 'Only the owner can download a backup.', 403)
        limit(digest + 'backup-download', 5)
        let file = ''
        try {
          file = await backups.createDownload()
          const info = await stat(file)
          const date = new Date().toISOString().slice(0, 10)
          res.writeHead(200, {
            'Content-Type': 'application/vnd.sqlite3',
            'Content-Length': info.size,
            'Content-Disposition': `attachment; filename="nurserylog-${date}.sqlite"`,
          })
          await pipeline(createReadStream(file), res)
          return
        } catch (error) {
          if (!res.headersSent && error instanceof BackupError) throw new ApiError(502, error.message)
          throw error
        } finally {
          if (file) rmSync(file, { force: true })
        }
      }
      if (endpoint === 'push' && (method === 'GET' || method === 'PUT' || method === 'DELETE')) {
        if (method === 'PUT') store.push.subscribe(digest, input)
        if (method === 'DELETE') store.push.remove(digest)
        return response(res, store.push.settings(digest))
      }
      if (endpoint === 'push/test' && method === 'POST') {
        limit(digest + 'push', 5)
        await store.push.test(digest)
        return response(res, { ok: true })
      }
      const member = endpoint.match(/^members\/([^/]+)$/)
      const entry = endpoint.match(/^entries\/([^/]+)(\/photo)?$/)
      let result: unknown = { ok: true }
      if (method === 'POST' && endpoint === 'logout') {
        store.logout(digest)
        res.setHeader('Set-Cookie', sessionCookie(''))
      } else if (method === 'DELETE' && member) {
        check(me.owner, 'Only the owner can remove a caregiver.', 403)
        store.revoke(member[1]!)
      } else if (method === 'PUT' && endpoint === 'baby') {
        check(me.owner, 'Only the owner can edit the baby profile.', 403)
        store.profile(input)
      } else if (method === 'PUT' && endpoint === 'newborn') {
        store.setNewbornEnabled(input.enabled)
      } else if (method === 'POST' && endpoint === 'entries') {
        result = store.save(me, input, false)
      } else if (method === 'POST' && endpoint === 'entries/import') {
        result = store.importEntries(me, input)
      } else if (method === 'GET' && entry?.[2]) {
        const image = store.photo(entry[1]!)
        res.writeHead(200, { 'Content-Type': 'image/jpeg', 'Content-Length': image.byteLength })
        return res.end(image)
      } else if (method === 'PUT' && entry && !entry[2]) {
        check(entry[1] === input.id, 'Entry ID mismatch.')
        result = store.save(me, input, true)
      } else if (method === 'DELETE' && entry && !entry[2]) {
        store.remove(entry[1]!, input.version)
      } else throw new ApiError(404, 'Not found.')
      broadcast((entry && endpoint !== 'entries/import') || endpoint === 'entries' ? me.id : undefined)
      return response(res, result)
    } catch (error) {
      if (res.headersSent || res.destroyed) return res.destroy()
      const known = error instanceof ApiError
      const message = known ? error.message : 'The server could not complete the request. Try again.'
      if (!known) console.error('Server error', (error as NodeJS.ErrnoException)?.code ?? 'unknown')
      response(res, plain ? message : { error: message }, known ? error.status : 500, plain)
    }
  })
  server.once('close', () => {
    clearInterval(heartbeat)
    clearInterval(reminders)
    backups.close()
    store.close()
  })
  return server
}

async function showPairing(dataDir: string, recovery: boolean) {
  const { default: encodeQR } = await import('qr')
  const origin = parseOrigin(process.env.PUBLIC_ORIGIN) ?? 'http://127.0.0.1:' + (process.env.PORT || 9182)
  const setup = resolve(dataDir, 'setup-code')
  check(existsSync(resolve(dataDir, 'nurserylog.sqlite')), 'Start the server first and use its DATA_DIR.')
  let code: string
  if (recovery) {
    const store = openStore(dataDir)
    try { code = store.recover() } finally { store.close() }
  } else {
    check(existsSync(setup), 'Already set up. Use Family on a connected device or run recover.')
    code = readFileSync(setup, 'utf8').trim()
  }
  const url = pairingLink(origin, { kind: recovery ? 'device' : 'setup', code })
  if (process.argv[3] === '--image') {
    process.stdout.write(encodeQR(url, 'gif', { border: 4, scale: 10 }))
    return
  }
  console.log(recovery ? 'Recover owner access within 15 minutes.' : 'Set up your family.')
  if (!process.env.PUBLIC_ORIGIN) console.log('Local only. Set PUBLIC_ORIGIN to your private HTTPS address for phone access.')
  console.log('Scan once at ' + origin + ' and keep this screen private.')
  // A white quiet zone stays white in both light and dark terminals.
  for (const line of encodeQR(url, 'ascii', { border: 4 }).trimEnd().split('\n')) {
    console.log('\x1b[97;40m' + line + '\x1b[0m')
  }
  console.log('Backup code: ' + code)
}

if (import.meta.main) {
  process.umask(0o077)
  const dataDir = resolve(process.env.DATA_DIR || 'data')
  if (process.argv[2] === 'recover' || process.argv[2] === 'pair') {
    try {
      await showPairing(dataDir, process.argv[2] === 'recover')
    } catch (e) {
      console.error(e instanceof ApiError ? e.message : 'Could not create the QR code. Check PUBLIC_ORIGIN and DATA_DIR.')
      process.exitCode = 1
    }
  } else {
    const host = process.env.HOST || '127.0.0.1'
    const port = Number(process.env.PORT || 9182)
    const server = createApp({
      dataDir,
      publicOrigin: process.env.PUBLIC_ORIGIN,
      vapidSubject: process.env.VAPID_SUBJECT,
      backupDir: process.env.BACKUP_DIR,
      backupTime: process.env.BACKUP_TIME,
      backupRetentionDays: process.env.BACKUP_RETENTION_DAYS,
    })
    server.listen(port, host, () => console.log(`NurseryLog listening on ${host}:${port}`))
    const stop = () => {
      server.close()
      server.closeAllConnections()
    }
    process.once('SIGTERM', stop)
    process.once('SIGINT', stop)
  }
}
