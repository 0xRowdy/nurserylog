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
  await expect(button(page,'Family')).toBeVisible()
}

async function checkLayout(page: Page, name: string) {
  expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(1)
  for (const panel of await page.locator('dialog[open],.tour').all()) {
    expect(await panel.evaluate(el => el.scrollWidth - el.clientWidth)).toBeLessThanOrEqual(1)
  }
  await page.screenshot({path:test.info().outputPath(name + '.png'), animations:'disabled',scale:'css'})
}

test('Family provides an installable Home Assistant component and revocable owner token', async ({page,familyServer}) => {
  await setup(page,familyServer)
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
