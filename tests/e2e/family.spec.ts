import { devices, type Page } from '@playwright/test'
import { test, expect } from './fixture.ts'

const button = (page: Page, name: string) => page.getByRole('button', { name, exact: true })
const navigate = (page: Page, name: string) =>
  page.getByRole('navigation', { name: 'Mobile navigation' }).getByRole('button', { name }).click()

test('two phones share timers and photos until the owner removes access', async ({
  page: owner, familyServer, playwright, browserName
}) => {
  const secondPhone = browserName === 'webkit' ? await playwright.chromium.launch() : await playwright.webkit.launch()
  try {
    const other = await secondPhone.newPage({
      ...(browserName === 'webkit' ? devices['Pixel 7'] : devices['iPhone 15']),
      baseURL: familyServer.origin,
      locale: 'en-US'
    })
    const errors: string[] = []
    for (const phone of [owner, other]) phone.on('pageerror', error => {
      // WebKit sometimes reports a Playwright hit-test failure from its injected listener.
      if (error.message === 'The provided value is non-finite' && error.stack?.includes('expectHitTarget')) return
      errors.push(error.message)
    })

    await test.step('Create the household and invite a second caregiver in Family', async () => {
      await owner.goto('/')
      await button(owner, 'Set up your family').click()
      await button(owner, 'Enter a code instead').click()
      await owner.getByLabel('Setup code').fill(familyServer.code)
      await owner.getByLabel('Your name').fill('Avery')
      await owner.getByLabel('Baby’s name').fill('Robin')
      const twoWeeksAgo = new Date(Date.now() - 14 * 86400_000).toISOString().slice(0, 10)
      await owner.getByLabel('Birth date').fill(twoWeeksAgo)
      await button(owner, 'Create family log').click()
      await expect(owner.getByRole('heading', { name: 'Robin’s day' })).toBeVisible()
      await navigate(owner, 'Family')
      await button(owner, 'Invite caregiver').click()
      await owner.getByText('Can’t scan? Use a code or link').click()
      const code = await owner.getByLabel('One-time code').inputValue()
      await button(owner, 'Close').click()
      await other.goto('/')
      await button(other, 'Connect this device').click()
      await button(other, 'Enter a code instead').click()
      await other.getByLabel('Invite or device code').fill(code)
      await other.getByLabel('Your name').fill('Casey')
      await button(other, 'Connect device').click()
      await expect(other.getByRole('heading', { name: 'Robin’s day' })).toBeVisible()
      await expect(owner.getByText('Casey', { exact: true })).toBeVisible()
      await navigate(owner, 'Today')
    })

    await test.step('Start nursing on one phone and finish it on the other without refreshing', async () => {
      await button(owner, 'Feed').click()
      await button(owner, 'Right').click()
      await button(owner, 'Start timer').click()
      const running = owner.getByRole('region', { name: 'Running timers' })
      await expect(running).toBeVisible()
      await other.getByRole('button', { name: /Nursing.*Finish/ }).click()
      await expect(other.getByRole('dialog')).toContainText('Logged by Avery')
      await other.getByLabel('Notes').fill('Finished after a pause')
      await button(other, 'Stop & save').click()
      await expect(running).toHaveCount(0)
      await expect(owner.getByRole('button', { name: /Nursing.*Right.*Finished after a pause.*Edited by Casey/ })).toBeVisible()
    })

    await test.step('Save a photo, reload, then edit and delete the shared milestone', async () => {
      await button(other, 'Milestone').click()
      await other.getByLabel('Milestone', { exact: true }).fill('First walk')
      await other.getByLabel('Add a photo').setInputFiles('public/icon-192.png')
      await expect(other.getByRole('img', { name: 'Attached memory' })).toBeVisible()
      await button(other, 'Save milestone').click()
      const row = owner.getByRole('button', { name: /First walk.*Casey/ })
      await expect(row).toBeVisible()
      await owner.reload()
      await expect(row).toBeVisible()
      const photo = row.getByRole('img', { name: 'Attached photo' })
      await photo.scrollIntoViewIfNeeded()
      await expect.poll(() => photo.evaluate(img => (img as HTMLImageElement).naturalWidth)).toBe(192)
      await other.getByRole('button', { name: /First walk.*Casey/ }).click()
      await other.getByLabel('Notes').fill('Unsent note on the other phone')
      await row.click()
      await owner.getByLabel('Milestone', { exact: true }).fill('First evening walk')
      await button(owner, 'Save changes').click()
      await expect(owner.getByText('First evening walk', { exact: true })).toBeVisible()
      await button(other, 'Save changes').click()
      await expect(other.getByRole('alert')).toContainText('Someone changed this entry')
      await expect(other.getByLabel('Notes')).toHaveValue('Unsent note on the other phone')
      await button(other, 'Close').click()
      await button(other, 'Discard').click()
      const edited = other.getByRole('button', { name: /First evening walk.*Edited by Avery/ })
      await expect(edited).toBeVisible()
      await edited.click()
      await expect(other.getByRole('img', { name: 'Attached memory' })).toBeVisible()
      await button(other, 'Delete entry').click()
      await button(other, 'Delete entry').click()
      await expect(owner.getByText('First evening walk')).toHaveCount(0)
      await expect(owner.getByRole('img', { name: 'Attached photo' })).toHaveCount(0)
    })

    await test.step('Revoke the second phone while it is viewing the journal', async () => {
      await navigate(other, 'Journal')
      await expect(other.getByText('Finished after a pause')).toBeVisible()
      await navigate(owner, 'Family')
      await button(owner, 'Remove').click()
      await button(owner, 'Remove caregiver').click()
      await expect(button(other, 'Connect this device')).toBeVisible()
      await other.reload()
      await expect(button(other, 'Connect this device')).toBeVisible()
      await expect(other.getByText('Finished after a pause')).toHaveCount(0)
      await navigate(owner, 'Journal')
      await expect(owner.getByText('Finished after a pause')).toBeVisible()
    })
    expect(errors).toEqual([])
  } finally {
    await secondPhone.close()
  }
})
