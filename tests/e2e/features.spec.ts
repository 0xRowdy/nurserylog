import { createECDH, randomBytes } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { unzipSync } from 'fflate'
import type { Page } from '@playwright/test'
import { test, expect } from './fixture.ts'

const button = (page: Page, name: string) => page.getByRole('button', {name, exact:true})
async function setup(page: Page, server: {origin:string,code:string}) {
  const result = await page.request.post('/api/obb/setup', {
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
  expect((await (await page.request.get('/api/obb/state')).json()).entries).toEqual([])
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
  const manifest = JSON.parse(new TextDecoder().decode(files['custom_components/openbabybuddy/manifest.json']))
  expect(manifest.domain).toBe('openbabybuddy')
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
  await page.evaluate(async () => { await navigator.serviceWorker.ready })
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
  const prefs = async () => (await (await page.request.get('/api/obb/push')).json()).preferences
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
      'OpenBabyBuddy','Another caregiver updated the family log.','obb-update'
    ])
  } finally { await browser.close() }
})
