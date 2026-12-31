import { createECDH, randomBytes } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { unzipSync, zipSync } from 'fflate'
import type { Page } from '@playwright/test'
import { test, expect } from './fixture.ts'

const button = (page: Page, name: string) => page.getByRole('button', {name, exact:true})
async function setup(page: Page, server: {origin:string,code:string}) {
  const result = await page.request.post('/api/nl/setup', {
    headers:{Origin:server.origin}, data:{code:server.code,name:'Casey',baby:{name:'Robin',birthDate:'2025-06-20',units:'metric'}}
  })
  expect(result.status()).toBe(200)
  await page.goto('/')
  await expect(button(page,'Take a tour')).toBeVisible()
}

async function checkLayout(page: Page, name: string) {
  expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(1)
  for (const panel of await page.locator('dialog[open],.tour').all()) {
    expect(await panel.evaluate(el => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1)
  }
  await page.screenshot({path:test.info().outputPath(name + '.png'), animations:'disabled',scale:'css'})
}

test('a skippable, replayable tour uses the real screens without adding records', async ({page, familyServer}) => {
  await setup(page,familyServer)
  const tour = page.getByRole('complementary',{name:'App tour'})
  await button(page,'Take a tour').click()
  await expect(tour).toContainText('1 of 5')
  await expect(tour.getByRole('heading')).toBeFocused()
  expect((await button(page,'Next').boundingBox())!.height).toBeGreaterThanOrEqual(46)
  await checkLayout(page,'handoff')
  await button(page,'Next').click()
  await button(page,'Feed').click()
  await expect(page.getByRole('dialog')).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(tour).toContainText('2 of 5')
  await page.setViewportSize({width:320,height:650})
  await checkLayout(page,'quick')
  await button(page,'Next').click()
  await page.getByRole('searchbox').fill('diaper')
  await expect(tour).toContainText('3 of 5')
  await button(page,'Back').click()
  await expect(tour).toContainText('2 of 5')
  await button(page,'Skip tour').click()
  await page.reload()
  await expect(button(page,'Family')).toBeVisible()
  await expect(button(page,'Take a tour')).toHaveCount(0)
  await button(page,'Family').click()
  await button(page,'App tour').click()
  await page.setViewportSize({width:1240,height:830})
  await checkLayout(page,'desktop')
  await button(page,'Next').click()
  await button(page,'Next').click()
  await checkLayout(page,'search')
  await button(page,'Next').click()
  await expect(page.getByLabel('Care metric')).toBeVisible()
  await checkLayout(page,'trends')
  await page.setViewportSize({width:768,height:900})
  await button(page,'Next').click()
  await expect(tour).toContainText('5 of 5')
  await checkLayout(page,'family')
  await button(page,'Finish').click()
  await expect(tour).toHaveCount(0)
  await expect(page.getByRole('heading',{name:'Robin’s day'})).toBeVisible()
  expect((await (await page.request.get('/api/nl/state')).json()).entries).toEqual([])
})

test('Family provides an installable Home Assistant component and revocable owner token', async ({page,familyServer}) => {
  await setup(page,familyServer)
  await button(page,'Dismiss tour invitation').click()
  await page.reload()
  await button(page,'Family').click()
  await button(page,'Home Assistant').click()
  const sheet = page.getByRole('dialog')
  await expect(sheet.getByLabel('Server address')).toHaveValue(familyServer.origin)
  await checkLayout(page,'home')
  const download = page.waitForEvent('download')
  await sheet.getByRole('link',{name:'Download integration'}).click()
  const files = unzipSync(readFileSync(await (await download).path()))
  const manifest = JSON.parse(new TextDecoder().decode(files['custom_components/nurserylog/manifest.json']))
  expect(manifest.domain).toBe('nurserylog')
  await button(page,'Generate Home Assistant token').click()
  const field = sheet.getByLabel('Home Assistant token')
  await expect(field).toHaveAttribute('type','password')
  const token = await field.inputValue()
  const headers = {Authorization:'Bearer ' + token}
  expect((await page.request.get('/api/home-assistant',{headers})).status()).toBe(200)
  await button(page,'Refresh connection status').click()
  await expect(sheet).toContainText('Last contact')
  await button(page,'Close').click()
  await button(page,'Home Assistant').click()
  await expect(button(page,'Replace existing token')).toBeVisible()
  await expect(field).toHaveCount(0)
  await button(page,'Revoke token').click()
  await button(page,'Cancel').click()
  await button(page,'Revoke token').click()
  await expect(sheet).toContainText('disconnect Home Assistant')
  await button(page,'Revoke token').click()
  await expect(button(page,'Generate Home Assistant token')).toBeEnabled()
  expect((await page.request.get('/api/home-assistant',{headers})).status()).toBe(401)
})

test('notifications explain Home Screen installation or blocked permission without prompting', async ({page, familyServer, browserName}) => {
  if (browserName === 'chromium') await page.addInitScript(() => Object.defineProperty(Notification,'permission',{get:() => 'denied'}))
  await setup(page,familyServer)
  await button(page,'Family').click()
  await button(page,'Notifications').click()
  await expect(page.getByRole('dialog')).toContainText(browserName === 'webkit' ? 'Home Screen' : 'Notifications are blocked')
  await expect(button(page,'Turn on notifications')).toHaveCount(0)
  await checkLayout(page,'permission')
})

test('a device opts into updates and optional reminders, tests delivery and turns off', async ({page, familyServer}) => {
  // Keep the production service worker and backend, substitute the vendor registration/acceptance.
  const subscription = {endpoint:'https://web.push.apple.com/' + randomBytes(16).toString('hex'),
    keys:{auth:randomBytes(16).toString('base64url'), p256dh:createECDH('prime256v1').generateKeys().toString('base64url')}}
  await page.addInitScript(data => {
    Object.defineProperty(navigator,'standalone',{value:true})
    Object.defineProperty(window,'PushManager',{value:class {}})
    let permission = 'default'
    Object.defineProperty(window,'Notification',{value:{
      get permission(){return permission},
      requestPermission:async () => { permission = 'granted'; return permission }
    }})
    let sub:unknown
    const pushManager = {
      getSubscription:async () => sub,
      subscribe:async (options:PushSubscriptionOptionsInit) => {
        if (permission !== 'granted' || !options.userVisibleOnly) throw Error('No consent')
        return sub = {...data,options,unsubscribe:async () => {sub = null},toJSON:() => data}
      }
    }
    Object.defineProperty(ServiceWorkerRegistration.prototype,'pushManager',{get:() => pushManager})
  },subscription)
  await setup(page,familyServer)
  // An installing worker may have no active registration on first lookup.
  await page.evaluate(() => {
    navigator.serviceWorker.getRegistration = async () => undefined
  })
  await button(page,'Family').click()
  await button(page,'Notifications').click()
  const dialog = page.getByRole('dialog')
  const updates = dialog.getByRole('checkbox')
  await expect(updates).toBeChecked()
  await expect(dialog.getByLabel('After a feed')).toHaveValue('0')
  await expect(dialog.getByLabel('After a diaper')).toHaveValue('0')
  expect((await dialog.getByLabel('After a diaper').boundingBox())!.height).toBeGreaterThanOrEqual(44)
  expect(await page.evaluate(() => Notification.permission)).toBe('default')
  await checkLayout(page,'preferences')
  await updates.uncheck()
  await expect(button(page,'Turn on notifications')).toBeDisabled()
  await dialog.getByLabel('After a feed').selectOption('90')
  await button(page,'Turn on notifications').click()
  await expect(dialog).toContainText('Notifications are on')
  await updates.check()
  await dialog.getByLabel('After a diaper').selectOption('120')
  await button(page,'Save changes').click()
  await expect(dialog).toContainText('settings saved')
  const prefs = async () => (await (await page.request.get('/api/nl/push')).json()).preferences
  expect(await prefs()).toEqual({updates:true,feed:90,diaper:120})
  await button(page,'Close').click()
  await page.locator('button.theme-btn:visible').click()
  await button(page,'Notifications').click()
  await expect(dialog.getByLabel('After a feed')).toHaveValue('90')
  await button(page,'Send a test notification').click()
  await expect(dialog).toContainText('Test sent')
  await checkLayout(page,'enabled')
  await button(page,'Turn off on this device').click()
  await expect(dialog).toContainText('Notifications are off')
  expect(await prefs()).toBeNull()
  await button(page,'Close').click()
  await page.getByRole('button',{name:/Newborn mode/}).click()
  await button(page,'Turn on newborn mode').click()
  await button(page,'Today').click()
  const enable = button(page,'Set up feed alerts on this phone')
  await enable.click()
  await expect(dialog).toContainText('shared feed reminder')
  await expect(dialog.getByLabel('After a feed')).toHaveCount(0)
  await updates.uncheck()
  await button(page,'Turn on notifications').click()
  await expect(dialog).toContainText('Notifications are on')
  expect(await prefs()).toEqual({updates:false,feed:0,diaper:0})
  await button(page,'Close').click()
  await expect(enable).toHaveCount(0)
  await button(page,'Family').click()
  await page.getByRole('button',{name:/Newborn mode/}).click()
  await button(page,'Turn off newborn mode').click()
  await button(page,'Notifications').click()
  await expect(dialog).toContainText('This device won’t get alerts')
})

test('installed worker handles offline navigation and Chromium push events', async ({page, familyServer, browserName, playwright}) => {
  await page.goto('/')
  await page.evaluate(async () => { await navigator.serviceWorker.ready })
  await page.context().setOffline(true)
  await page.reload()
  await expect(page.getByRole('heading')).toHaveText('Can’t reach your family server')
  if (browserName !== 'chromium') return

  // Only full Chromium supports notification permission in the worker. Inject a
  // local push, then check that the real showNotification call succeeded.
  const browser = await playwright.chromium.launch({channel:'chromium'})
  try {
    const context = await browser.newContext({permissions:['notifications']})
    const client = await context.newPage()
    const cdp = await context.newCDPSession(client)
    let registrationId = ''
    cdp.on('ServiceWorker.workerRegistrationUpdated', ({registrations}) => {
      for (const reg of registrations) if (reg.scopeURL === familyServer.origin + '/') registrationId = reg.registrationId
    })
    await cdp.send('ServiceWorker.enable')
    await client.goto(familyServer.origin)
    await client.evaluate(async () => { await navigator.serviceWorker.ready })
    await expect.poll(() => registrationId).not.toBe('')
    const worker = context.serviceWorkers()[0]
    await worker.evaluate(() => {
      const registration = Reflect.get(globalThis, 'registration') as ServiceWorkerRegistration
      const show = registration.showNotification.bind(registration)
      registration.showNotification = async (title, options) => {
        await show(title, options)
        Object.assign(globalThis, {shown:[title,options?.body,options?.tag]})
      }
    })
    await cdp.send('ServiceWorker.deliverPushMessage',{origin:familyServer.origin,registrationId,data:JSON.stringify({event:'update',note:'Private text'})})
    await expect.poll(() => worker.evaluate(() => Reflect.get(globalThis,'shown'))).toEqual([
      'NurseryLog','Another caregiver updated the family log.','nl-update'
    ])
    await cdp.send('ServiceWorker.deliverPushMessage',{origin:familyServer.origin,registrationId,data:JSON.stringify({event:'feed'})})
    await expect.poll(() => worker.evaluate(() => Reflect.get(globalThis,'shown'))).toEqual([
      'NurseryLog','Time for the next feed. Check the family log.','nl-feed'
    ])
  } finally { await browser.close() }
})

test('newborn countdown follows a shared nursing timer and keeps both choices for the next bottle', async ({page, familyServer, browser}) => {
  await setup(page,familyServer)
  const other = await browser.newPage({baseURL:familyServer.origin, viewport:{width:390,height:844}})
  const headers = {Origin:familyServer.origin}
  const invite = await page.request.post('/api/nl/invites',{headers,data:{device:false}})
  const join = await other.request.post('/api/nl/join',{headers,data:{code:(await invite.json()).code,name:'Emery'}})
  expect(join.status()).toBe(200)
  await other.goto('/')
  const next = (p:Page) => p.getByRole('button',{name:/^Next feed|^Feed due/})
  const mode = (p:Page) => p.getByRole('switch',{name:'Newborn mode'})
  try {
    await expect(next(page)).toHaveCount(0)
    await button(page,'Feed').click()
    await expect(mode(page)).not.toBeChecked()
    await mode(page).click()
    await expect(button(page,'Start')).toHaveAttribute('aria-pressed','true')
    await expect(page.getByLabel('Next feed after')).toHaveValue('120')
    await checkLayout(page,'newborn-default')
    await button(page,'Start timer').click()
    await expect(next(other)).toContainText('2h from feed start')
    await expect(next(other).getByRole('timer')).toHaveCSS('font-variant-numeric','tabular-nums')
    await expect(next(other).getByRole('timer')).toHaveText(/^(02:00:00|01:59:\d\d)$/)
    await other.getByRole('button',{name:/Nursing.*Finish/}).click()
    await button(other,'End').click()
    await other.getByLabel('Next feed after').selectOption('150')
    await expect(other.getByRole('dialog')).toContainText('Countdown starts when this feed ends')
    await button(other,'Save changes').click()
    await expect(next(page)).toContainText('Countdown starts when this feed ends')
    await expect(next(page).getByRole('timer')).toHaveCount(0)
    await next(page).click()
    await button(page,'Stop & save').click()
    await expect(next(other)).toContainText('2h 30m from feed end')
    await expect(next(other).getByRole('timer')).toHaveText(/^02:(30:00|29:\d\d)$/)
    await page.reload()
    await expect(next(page)).toContainText('2h 30m from feed end')
    await checkLayout(page,'newborn-home')
    await button(page,'Feed').click()
    await button(page,'Bottle').click()
    await expect(mode(page)).toBeChecked()
    await expect(button(page,'End')).toHaveAttribute('aria-pressed','true')
    await expect(page.getByLabel('Next feed after')).toHaveValue('150')
    await page.getByLabel('Amount (ml)').fill('52')
    await page.setViewportSize({width:320,height:640})
    await page.getByLabel('Next feed after').selectOption('custom')
    await page.getByLabel('Interval in minutes').fill('95')
    await checkLayout(page,'newborn-bottle')
    await button(page,'Save feed').click()
    await expect(next(other)).toContainText('1h 35m from logged time')
    await other.reload()
    await button(other,'Feed').click()
    await expect(other.getByLabel('Interval in minutes')).toHaveValue('95')
    await button(other,'Close').click()
    await button(other,'Family').click()
    await other.getByRole('button',{name:/Newborn mode/}).click()
    await button(other,'Turn off newborn mode').click()
    await expect(next(page)).toHaveCount(0)
    await button(page,'Feed').click()
    await expect(mode(page)).not.toBeChecked()
    await mode(page).click()
    await expect(page.getByLabel('Interval in minutes')).toHaveValue('95')
    await button(page,'Close').click()
    await expect(next(page)).toHaveCount(0)
  } finally {await other.close()}
})

test('newborn mode handles no feeds, an overdue countdown and a manual end time', async ({page,familyServer}) => {
  await setup(page,familyServer)
  await button(page,'Family').click()
  await page.getByRole('button',{name:/Newborn mode/}).click()
  await checkLayout(page,'newborn-settings')
  await button(page,'Turn on newborn mode').click()
  await button(page,'Today').click()
  await page.getByRole('button',{name:/Log a feed to start the countdown/}).click()
  await button(page,'Bottle').click()
  await button(page,'End').click()
  const stamp = (ago:number) => page.evaluate(mins => {
    const d = new Date(Date.now()-mins*60000)
    return new Date(d.getTime()-d.getTimezoneOffset()*60000).toISOString().slice(0,16)
  },ago)
  await page.getByLabel('Date and time').fill(await stamp(180))
  await page.getByLabel('End time · Optional').fill(await stamp(130))
  await page.getByLabel('Amount (ml)').fill('45')
  await button(page,'Save feed').click()
  await expect(page.getByRole('timer')).toHaveText(/1[01]m overdue/)
  await page.locator('button.theme-btn:visible').click()
  await checkLayout(page,'newborn-overdue')
  await page.setViewportSize({width:1200,height:830})
  await checkLayout(page,'newborn-desktop')
  await page.getByRole('button',{name:/^Feed due/}).click()
  await button(page,'Delete entry').click()
  await button(page,'Delete entry').click()
  await expect(page.getByRole('button',{name:/Log a feed to start the countdown/})).toBeVisible()
})

for (const tool of ['Notifications','Home Assistant']) {
  test(tool + ' clears the journal on session expiry', async ({page,familyServer}) => {
    await setup(page,familyServer)
    await button(page,'Family').click()
    await page.context().clearCookies()
    await button(page,tool).click()
    await expect(button(page,'Connect this device')).toBeVisible()
    await expect(page.getByText('Robin')).toHaveCount(0)
    await expect(button(page,'Today')).toHaveCount(0)
  })
}

test('a lost response can be retried after the newborn switch syncs', async ({page,familyServer}) => {
  await setup(page,familyServer)
  await button(page,'Feed').click()
  await page.getByRole('switch',{name:'Newborn mode'}).click()
  await button(page,'Bottle').click()
  await page.getByLabel('Amount (ml)').fill('52')
  // Let the server commit and publish the revision, but lose the first response.
  await page.evaluate(() => {
    const send = window.fetch
    let first = true
    window.fetch = async (...args) => {
      const result = await send(...args)
      if (first && result.url.endsWith('/api/nl/entries') && result.ok) {
        first = false
        throw Error('Network lost after save')
      }
      return result
    }
  })
  await button(page,'Save feed').click()
  await expect(page.getByRole('alert')).toContainText('Can’t reach')
  await expect(page.locator('.next-feed')).toBeAttached()
  await button(page,'Save feed').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  const state = await (await page.request.get('/api/nl/state')).json()
  expect(state.entries).toHaveLength(1)
  expect(state.newborn.enabled).toBe(true)
})

test('clearing an existing bottle end time leaves it editable with newborn mode off', async ({page,familyServer}) => {
  await setup(page,familyServer)
  const now = Date.now()
  const entry = {id:crypto.randomUUID(),kind:'feed',method:'bottle',amountMl:53,start:now-20*60_000,end:now-10*60_000}
  const response = await page.request.post('/api/nl/entries',{headers:{Origin:familyServer.origin},data:entry})
  expect(response.ok()).toBe(true)
  await page.getByRole('button',{name:/^Last feed.*53 ml/}).click()
  const end = page.getByLabel('End time · Optional')
  const original = await end.inputValue()
  await end.clear()
  await expect(end).toBeVisible()
  await end.fill(original)
  await button(page,'Save changes').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  expect((await (await page.request.get('/api/nl/state')).json()).entries[0].end).toBe(entry.end)
})

test('Family imports CSV and ZIP exports with preview, duplicate skipping and responsive layout', async ({page,familyServer}) => {
  await setup(page,familyServer)
  await button(page,'Dismiss tour invitation').click()
  await button(page,'Family').click()
  await button(page,'Import from another app').click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByRole('heading',{name:'Import data'})).toBeVisible()

  // Upload a Huckleberry CSV export
  const huckleberry = [
    'Type,Start,End,Duration,Start Condition,Start Location,End Condition,Notes',
    'Sleep,2025-06-22 09:00,2025-06-22 10:15,01:15,,Crib,,Morning nap',
    'Feed,2025-06-22 08:00,2025-06-22 08:00,,Formula,Bottle,120ml,Hungry',
    'Diaper,2025-06-22 10:30,,Yellow,,,Both,Heavy',
  ].join('\n')
  await dialog.locator('input[type="file"]').setInputFiles({
    name: 'huckleberry.csv',
    mimeType: 'text/csv',
    buffer: Buffer.from(huckleberry, 'utf8'),
  })
  await expect(dialog).toContainText('3 entries ready to import')
  await expect(dialog).toContainText('Detected: Huckleberry')
  await checkLayout(page, 'import-preview')
  await button(page, 'Import 3 entries').click()
  await expect(dialog).toHaveCount(0)
  await expect(page.getByRole('status')).toContainText('Imported 3 entries')

  // Verify entries appear in Journal
  await button(page, 'Journal').click()
  await expect(page.getByText('Morning nap')).toBeVisible()
  await expect(page.getByText('120 ml')).toBeVisible()

  // Re-upload the same file -> all 3 detected as already in journal
  await button(page, 'Family').click()
  await button(page, 'Import from another app').click()
  await dialog.locator('input[type="file"]').setInputFiles({
    name: 'huckleberry.csv',
    mimeType: 'text/csv',
    buffer: Buffer.from(huckleberry, 'utf8'),
  })
  await expect(dialog).toContainText('0 entries ready to import')
  await expect(dialog).toContainText('3 already in journal')
  await expect(button(page, 'Import 0 entries')).toBeDisabled()

  // Upload a Baby Tracker (Nighp) ZIP export containing separate category CSVs
  const zip = zipSync({
    'Robin_sleep.csv': new TextEncoder().encode('Baby,Time,Duration(minutes),Note\nRobin,6/23/2025 1:00 PM,45,Stroller nap'),
    'Robin_diaper.csv': new TextEncoder().encode('Baby,Time,Status,Note\nRobin,6/23/2025 2:00 PM,Wet,Quick change'),
  })
  await dialog.locator('input[type="file"]').setInputFiles({
    name: 'baby_tracker_export.zip',
    mimeType: 'application/zip',
    buffer: Buffer.from(zip),
  })
  await expect(dialog).toContainText('2 entries ready to import')
  await expect(dialog).toContainText('Detected: Baby Tracker (Nighp)')
  await page.setViewportSize({ width: 320, height: 650 })
  await checkLayout(page, 'import-mobile')
  await button(page, 'Import 2 entries').click()
  await expect(dialog).toHaveCount(0)

  const state = await (await page.request.get('/api/nl/state')).json()
  expect(state.entries).toHaveLength(5)

  // Upload a Hatch Baby sectioned CSV export
  await button(page, 'Import from another app').click()
  const hatch = [
    'Baby Name,Start Time,End Time,Activity,Amount,Percentile,Duration,Info,Notes',
    '=== BEGIN Weights ===',
    'Robin,06/24/2025 8:00 AM,,WEIGHT,10lb 4.00oz,45,,,Hatch scale weigh-in',
    '=== END Weights ===',
    '=== BEGIN Diapers ===',
    'Robin,06/24/2025 9:00 AM,,DIAPER,,,,Wet,Morning diaper',
    '=== END Diapers ===',
  ].join('\n')
  await dialog.locator('input[type="file"]').setInputFiles({
    name: 'hatch_export.csv',
    mimeType: 'text/csv',
    buffer: Buffer.from(hatch, 'utf8'),
  })
  await expect(dialog).toContainText('2 entries ready to import')
  await expect(dialog).toContainText('Detected: Hatch Baby')
  await button(page, 'Import 2 entries').click()
  await expect(dialog).toHaveCount(0)

  const stateAfterHatch = await (await page.request.get('/api/nl/state')).json()
  expect(stateAfterHatch.entries).toHaveLength(7)
})

test('Import handles column mapping without closing, multi-child selection, bad ZIPs and server errors', async ({page,familyServer}) => {
  await setup(page,familyServer)
  await button(page,'Dismiss tour invitation').click()
  await button(page,'Family').click()
  await button(page,'Import from another app').click()
  const dialog = page.getByRole('dialog')

  // Bad ZIP shows a clear error alert
  await dialog.locator('input[type="file"]').setInputFiles({
    name: 'corrupt_export_with_very_long_filename_0123456789abcdef0123456789abcdef.zip',
    mimeType: 'application/zip',
    buffer: Buffer.from('not a zip', 'utf8'),
  })
  await expect(dialog.getByRole('alert')).toContainText('Could not unzip')

  // Custom CSV headers open Column mapping automatically and keep it open while editing dropdowns
  const customCsv = [
    'EventKind,WhenStarted,MinutesSpent,Memo',
    'Sleep,2025-06-24 09:00,45,Mapped nap',
  ].join('\n')
  await dialog.locator('input[type="file"]').setInputFiles({
    name: 'cubtale_custom_export_with_very_long_filename_0123456789abcdef.csv',
    mimeType: 'text/csv',
    buffer: Buffer.from(customCsv, 'utf8'),
  })
  const mappingDetails = dialog.locator('details.import-mapping')
  await expect(mappingDetails).toHaveAttribute('open', '')
  await mappingDetails.getByLabel('Activity / type').selectOption('EventKind')
  await mappingDetails.getByLabel('Start time').selectOption('WhenStarted')
  await mappingDetails.getByLabel('Duration').selectOption('MinutesSpent')
  await mappingDetails.getByLabel('Notes').selectOption('Memo')
  // Panel must remain open after mapping produces valid rows!
  await expect(mappingDetails).toHaveAttribute('open', '')
  await expect(dialog).toContainText('1 entry ready to import')
  await page.setViewportSize({ width: 320, height: 650 })
  await checkLayout(page, 'import-mapping-mobile')

  // Simulate a server error on import and verify the alert is rendered inside the action bar and retry succeeds
  await page.evaluate(() => {
    const send = window.fetch
    let failOnce = true
    window.fetch = async (...args) => {
      if (failOnce && String(args[0]).endsWith('/api/nl/entries/import')) {
        failOnce = false
        return new Response(JSON.stringify({ error: 'Temporary server error.' }), { status: 500, headers: { 'Content-Type': 'application/json' } })
      }
      return send(...args)
    }
  })
  await button(page, 'Import 1 entry').click()
  await expect(dialog.locator('.sheet-actions [role="alert"]')).toContainText('Temporary server error.')
  await button(page, 'Import 1 entry').click()
  await expect(dialog).toHaveCount(0)

  // Multi-child export requires selecting a child before importing
  await button(page, 'Import from another app').click()
  const multiChild = [
    'child,time,wet,solid,color,amount,notes',
    'Robin,2025-06-25T09:00:00Z,True,False,,,Robin diaper',
    'Alex,2025-06-25T10:00:00Z,False,True,,,Alex diaper',
  ].join('\n')
  await dialog.locator('input[type="file"]').setInputFiles({
    name: 'changes.csv',
    mimeType: 'text/csv',
    buffer: Buffer.from(multiChild, 'utf8'),
  })
  await expect(dialog).toContainText('Multiple children found')
  await expect(button(page, 'Import 2 entries')).toBeDisabled()
  await dialog.getByLabel(/Multiple children found/).selectOption('Robin')
  await expect(dialog).toContainText('1 entry ready to import')
  await button(page, 'Import 1 entry').click()
  await expect(dialog).toHaveCount(0)

  const state = await (await page.request.get('/api/nl/state')).json()
  expect(state.entries).toHaveLength(2)
  expect(state.entries.some((e: { note?: string }) => e.note === 'Alex diaper')).toBe(false)
})

test('Family lets the owner verify, trigger and download backups while hiding them from caregivers', async ({ page, familyServer, browser }) => {
  await setup(page, familyServer)
  await button(page, 'Dismiss tour invitation').click()
  await button(page, 'Feed').click()
  await button(page, 'Bottle').click()
  await page.getByLabel('Amount (ml)').fill('80')
  await button(page, 'Save feed').click()

  await button(page, 'Family').click()
  await button(page, 'Backups').click()
  const sheet = page.getByRole('dialog')
  await expect(sheet).toContainText('No backup saved yet')
  await expect(sheet).toContainText('Runs nightly at 03:10')
  await page.setViewportSize({ width: 320, height: 650 })
  await checkLayout(page, 'backups-mobile')

  await button(page, 'Back up now').click()
  await expect(sheet).toContainText('Last backup ·')
  await expect(sheet).toContainText('1 daily copy kept')

  const download = page.waitForEvent('download')
  await sheet.getByRole('link', { name: 'Download backup (.sqlite)' }).click()
  const bytes = readFileSync(await (await download).path())
  expect(bytes.subarray(0, 16).toString('utf8')).toBe('SQLite format 3\0')
  await button(page, 'Close').click()

  // Non-owner caregivers should not see owner-only Backups controls.
  const other = await browser.newPage({ baseURL: familyServer.origin, viewport: { width: 390, height: 844 } })
  try {
    const invite = await page.request.post('/api/nl/invites', { headers: { Origin: familyServer.origin }, data: { device: false } })
    const joined = await other.request.post('/api/nl/join', { headers: { Origin: familyServer.origin }, data: { code: (await invite.json()).code, name: 'Emery' } })
    expect(joined.status()).toBe(200)
    await other.goto('/')
    await button(other, 'Family').click()
    await expect(button(other, 'Backups')).toHaveCount(0)
  } finally {
    await other.close()
  }
})
