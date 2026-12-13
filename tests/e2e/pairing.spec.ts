import type { Page } from '@playwright/test'
import encodeQR from 'qr'
import { test, expect } from './fixture.ts'

const button = (page: Page, name: string) => page.getByRole('button', { name, exact:true })
const upload = (page: Page, buffer: Buffer, type = 'gif') =>
  page.locator('input[type=file]').setInputFiles({name:'pair.' + type, mimeType:'image/' + type, buffer})

test('scan setup, invite and recovery QR images and open a one-use device link', async ({page, browser, familyServer}) => {
  const other = await browser.newPage({baseURL:familyServer.origin, viewport:{width:360,height:780}})
  const requests: string[] = []
  for (const phone of [page, other]) phone.on('request', request => {
    if (new URL(request.url()).origin !== familyServer.origin || request.url().includes(familyServer.code)) requests.push(request.url())
  })
  try {
    await page.goto('/')
    await button(page, 'Set up your family').click()
    await upload(page, Buffer.from(encodeQR('https://elsewhere.example/#setup=' + familyServer.code,'gif',{scale:6})))
    await expect(page.getByRole('alert')).toContainText('Use an OpenBabyBuddy QR')
    await upload(page, familyServer.qr('pair'))
    await expect(page.getByLabel('Setup code')).toHaveCount(0)
    await page.getByLabel('Your name').fill('Alex')
    await page.getByLabel('Baby’s name').fill('Robin')
    await page.getByLabel('Birth date').fill('2025-06-21')
    await button(page, 'Create family log').click()
    await button(page, 'Family').click()
    await button(page, 'Invite caregiver').click()
    const image = page.getByRole('img', {name:'Caregiver invitation QR code'})
    await expect(image).toBeVisible()
    await expect(page.getByLabel('One-time code')).toBeHidden()
    const screenshot = await image.screenshot({animations:'disabled'})
    await button(page, 'Close').click()
    await other.goto('/')
    await button(other, 'Connect this device').click()
    await upload(other, screenshot, 'png')
    await expect(other.getByLabel('Your name')).toHaveAttribute('required', '')
    await expect(other.getByLabel('Invite or device code')).toHaveCount(0)
    await expect(page.getByText('Casey', {exact:true})).toHaveCount(0)
    await other.getByLabel('Your name').fill('Casey')
    await button(other, 'Connect device').click()
    await expect(page.getByText('Casey',{exact:true})).toBeVisible()
    await button(page, 'Link my device').click()
    await expect(page.getByRole('img', {name:'Device sign-in QR code'})).toBeVisible()
    await page.getByText('Can’t scan? Use a code or link').click()
    const link = await page.getByLabel('Private link with code').inputValue()
    await other.context().clearCookies()
    await other.goto('about:blank')
    await other.goto(link)
    await expect(other).toHaveURL(familyServer.origin + '/')
    await expect(other.getByLabel('Your name')).toHaveCount(0)
    await button(other, 'Connect device').click()
    await expect(other.getByRole('heading',{name:'Robin’s day'})).toBeVisible()
    await other.context().clearCookies()
    await other.goto('about:blank')
    await other.goto(link)
    await button(other, 'Connect device').click()
    await expect(other.getByRole('alert')).toContainText('already used')
    await button(other, 'Back').click()
    await upload(other, familyServer.qr('recover'))
    await button(other, 'Connect device').click()
    await expect(other.getByRole('heading',{name:'Robin’s day'})).toBeVisible()
    expect(requests).toEqual([])
  } finally { await other.close() }
})

test('camera denial keeps manual pairing available', async ({page, familyServer}) => {
  await page.addInitScript(() => {
    Object.defineProperty(navigator, 'mediaDevices', {value:{getUserMedia: async () => { throw Error('denied') }}})
  })
  await page.goto('/')
  await button(page, 'Set up your family').click()
  await button(page, 'Scan QR code').click()
  await expect(page.getByRole('alert')).toContainText('Camera unavailable')
  await button(page, 'Enter a code instead').click()
  await page.getByLabel('Setup code').fill(familyServer.code)
  await expect(page.getByLabel('Your name')).toBeVisible()
})

test('a camera link opened in the welcome tab clears the fragment and waits for confirmation', async ({page, familyServer}) => {
  await page.goto('/')
  await expect(button(page, 'Set up your family')).toBeVisible()
  await page.goto('/#setup=' + familyServer.code)
  await expect(page).toHaveURL(familyServer.origin + '/')
  await expect(page.getByLabel('Baby’s name')).toBeVisible()
  await expect(page.getByLabel('Setup code')).toHaveCount(0)
  expect(await (await page.request.get('/api/status')).json()).toEqual({setup:true})
})

test('camera reads a live QR frame and releases the stream before confirmation', async ({page, familyServer}) => {
  await page.goto('/')
  await button(page, 'Set up your family').click()
  await page.evaluate(async src => {
    const image = new Image()
    image.src = src
    await image.decode()
    const canvas = document.createElement('canvas')
    canvas.width = canvas.height = image.width
    const stream = canvas.captureStream(10)
    const track = stream.getVideoTracks()[0]
    const timer = setInterval(() => {
      if (track.readyState === 'ended') {
        clearInterval(timer)
        document.body.dataset.camera = 'released'
      } else canvas.getContext('2d')!.drawImage(image, 0, 0)
    }, 100)
    Object.defineProperty(navigator, 'mediaDevices', {value:{getUserMedia: async () => stream}})
  }, 'data:image/gif;base64,' + familyServer.qr('pair').toString('base64'))
  await button(page, 'Scan QR code').click()
  await expect(page.getByLabel('Baby’s name')).toBeVisible()
  await expect(page.locator('body')).toHaveAttribute('data-camera', 'released')
  expect(await (await page.request.get('/api/status')).json()).toEqual({setup:true})
})
