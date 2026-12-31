import type { Page } from '@playwright/test'
import type { Entry, EntryInput, State, Units } from '../../shared/types.ts'
import { test, expect } from './fixture.ts'

type Server = { origin: string, code: string }
const button = (page: Page, name: string) => page.getByRole('button', { name, exact: true })
const minute = 60_000

async function setup(page: Page, server: Server, units: Units) {
  const result = await page.request.post('/api/nl/setup', {
    headers: { Origin: server.origin }, data: { code: server.code, name: 'Casey', baby: { name: 'Robin', birthDate: '2025-06-20', units } }
  })
  expect(result.status()).toBe(200)
}

/** Stores an entry the way a shortcut, Home Assistant or an import would. */
async function store(page: Page, server: Server, entry: Omit<EntryInput, 'id'>) {
  const id = crypto.randomUUID()
  const result = await page.request.post('/api/nl/entries', { headers: { Origin: server.origin }, data: { id, ...entry } })
  expect(result.ok(), await result.text()).toBe(true)
  return id
}

async function stored(page: Page, id: string) {
  const state: State = await (await page.request.get('/api/nl/state')).json()
  return state.entries.find(e => e.id === id)!
}

const content = ({ version, updatedBy, ...rest }: Entry) => rest

async function open(page: Page, note: string) {
  await page.getByRole('searchbox').fill(note)
  await page.locator('main').getByRole('button', { name: new RegExp(note) }).click()
  await expect(page.getByRole('dialog')).toBeVisible()
}

test('saving an untouched entry keeps exactly what was stored', async ({ page, familyServer }) => {
  await setup(page, familyServer, 'us')
  const now = Date.now()
  const samples: Omit<EntryInput, 'id'>[] = [
    { kind: 'feed', method: 'bottle', amountMl: 88.7, title: 'At the park', start: now - 60 * minute },
    { kind: 'feed', method: 'bottle', amountMl: 90, milk: 'formula', start: now - 50 * minute, end: now - 45 * minute + 1234 },
    // Shows as 0 fl oz.
    { kind: 'feed', method: 'bottle', amountMl: 0.1, milk: 'breast', start: now - 48 * minute },
    { kind: 'feed', method: 'solids', food: 'Pear', running: true, start: now - 40 * minute },
    { kind: 'pump', amountMl: 61.3, start: now - 90 * minute },
    { kind: 'pump', running: true, start: now - 15 * minute },
    { kind: 'diaper', diaper: 'wet', color: 'Pale', start: now - 30 * minute },
    { kind: 'sleep', title: 'In the car', start: now - 200 * minute, end: now - 150 * minute },
    { kind: 'growth', weightG: 3063, lengthCm: 50.6, headCm: 35.1, start: now - 300 * minute },
    { kind: 'temperature', tempC: 37.123, title: 'Before the bath', start: now - 310 * minute },
    { kind: 'medicine', title: 'Vitamin D', dose: 'One\ndrop', start: now - 320 * minute },
    // Logged by a phone whose clock runs ahead of this one.
    { kind: 'note', title: 'Clock', start: now + 3 * minute },
  ]
  const ids: string[] = []
  for (const [index, entry] of samples.entries()) ids.push(await store(page, familyServer, { ...entry, note: `Sample ${index}.\r\nSecond line` }))
  await page.goto('/')
  await button(page, 'Journal').click()
  for (const [index, id] of ids.entries()) {
    const before = await stored(page, id)
    await open(page, `Sample ${index}.`)
    await button(page, 'Save changes').click()
    await expect(page.getByRole('dialog')).toHaveCount(0)
    const after = await stored(page, id)
    expect(after.version).toBe(before.version + 1)
    expect(content(after)).toEqual(content(before))
  }
})

test('details nobody recorded show as missing and stay easy to add', async ({ page, familyServer }) => {
  await setup(page, familyServer, 'metric')
  const now = Date.now()
  const bottle = await store(page, familyServer, { kind: 'feed', method: 'bottle', amountMl: 80, note: 'First', start: now - 60 * minute })
  const pump = await store(page, familyServer, { kind: 'pump', amountMl: 60, note: 'Second', start: now - 50 * minute })
  await page.goto('/')
  await button(page, 'Journal').click()
  await open(page, 'First')
  const milk = page.getByRole('combobox', { name: 'Milk' })
  await expect(milk.locator('option:checked')).toHaveText('Not recorded')
  await milk.selectOption('formula')
  await button(page, 'Save changes').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  expect((await stored(page, bottle)).milk).toBe('formula')
  await open(page, 'Second')
  for (const side of ['Left', 'Right', 'Both']) await expect(button(page, side)).toHaveAttribute('aria-pressed', 'false')
  await button(page, 'Left').click()
  await button(page, 'Save changes').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  expect((await stored(page, pump)).side).toBe('left')
  // A new bottle still starts with the usual choice.
  await button(page, 'Today').click()
  await button(page, 'Feed').click()
  await button(page, 'Bottle').click()
  await expect(milk).toHaveValue('breast')
  await expect(milk.getByRole('option', { name: 'Not recorded' })).toHaveCount(0)
})

test('changing the feeding method keeps the end time and a running timer', async ({ page, familyServer }) => {
  await setup(page, familyServer, 'metric')
  const now = Date.now()
  const finished = await store(page, familyServer, { kind: 'feed', method: 'nursing', side: 'left', note: 'Finished', start: now - 60 * minute, end: now - 45 * minute + 999 })
  const running = await store(page, familyServer, { kind: 'feed', method: 'nursing', side: 'left', note: 'Ongoing', running: true, start: now - 20 * minute })
  const before = await stored(page, finished)
  await page.goto('/')
  await button(page, 'Journal').click()
  for (const [note, amount] of [['Finished', '40'], ['Ongoing', '30']]) {
    await open(page, note)
    await button(page, 'Bottle').click()
    await page.getByLabel('Amount (ml)').fill(amount)
    await button(page, 'Save changes').click()
    await expect(page.getByRole('dialog')).toHaveCount(0)
  }
  expect(await stored(page, finished)).toMatchObject({ method: 'bottle', amountMl: 40, end: before.end })
  expect(await stored(page, finished)).not.toHaveProperty('side')
  expect(await stored(page, running)).toMatchObject({ method: 'bottle', amountMl: 30, running: true })
  // A finished bottle turned back into nursing keeps its end too.
  await open(page, 'Finished')
  await button(page, 'Nursing').click()
  await expect(button(page, 'Start & end')).toHaveAttribute('aria-pressed', 'true')
  await button(page, 'Save changes').click()
  const alert = page.getByRole('alert')
  await expect(alert).toHaveText('Choose a side.')
  // The same error again is a new alert, or a screen reader would stay silent.
  await alert.evaluate(el => { el.dataset.seen = '' })
  await button(page, 'Save changes').click()
  await expect(alert).toHaveText('Choose a side.')
  await expect(alert).not.toHaveAttribute('data-seen')
  await expect(button(page, 'Save changes')).toBeFocused()
  await button(page, 'Right').click()
  await button(page, 'Save changes').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  expect(await stored(page, finished)).toMatchObject({ method: 'nursing', side: 'right', end: before.end })
})

test('choices can be tried out without losing what was entered', async ({ page, familyServer }) => {
  await setup(page, familyServer, 'metric')
  const now = Date.now()
  const bottle = await store(page, familyServer, { kind: 'feed', method: 'bottle', amountMl: 80, milk: 'breast', note: 'Night bottle', start: now - 60 * minute })
  const diaper = await store(page, familyServer, { kind: 'diaper', diaper: 'dirty', color: 'Green', note: 'Night diaper', start: now - 50 * minute })
  await page.goto('/')
  await button(page, 'Journal').click()
  await open(page, 'Night bottle')
  // Looking at another method and coming back changes nothing.
  await button(page, 'Nursing').click()
  await button(page, 'Bottle').click()
  await button(page, 'Close').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)

  await open(page, 'Night bottle')
  await page.getByLabel('Amount (ml)').fill('90')
  await page.getByRole('combobox', { name: 'Milk' }).selectOption('formula')
  await button(page, 'Solids').click()
  await page.getByLabel('Food and amount').fill('Pear')
  await button(page, 'Bottle').click()
  await button(page, 'Save changes').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  expect(await stored(page, bottle)).toMatchObject({ amountMl: 90, milk: 'formula' })

  await open(page, 'Night diaper')
  await page.getByLabel('Stool color').fill('Brown')
  await button(page, 'Wet').click()
  await button(page, 'Dirty').click()
  await button(page, 'Save changes').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  expect((await stored(page, diaper)).color).toBe('Brown')

  // A new entry remembers the start picked for each timing. A timer still starts now.
  await button(page, 'Today').click()
  await button(page, 'Sleep').click()
  const start = page.getByLabel('Start', { exact: true })
  const opened = await start.inputValue()
  await button(page, 'Start & end').click()
  await start.fill('2026-01-05T21:30')
  await button(page, 'Timer').click()
  await expect(start).toHaveValue(opened)
  await button(page, 'Start & end').click()
  await expect(start).toHaveValue('2026-01-05T21:30')
  // It is still something to lose while the timer shows.
  await button(page, 'Timer').click()
  await button(page, 'Close').click()
  await button(page, 'Discard').click()

  // The start picked last for a feed that is over stays with it, whatever the method.
  await button(page, 'Feed').click()
  await button(page, 'Start & end').click()
  await start.fill('2026-01-05T09:00')
  await button(page, 'Timer').click()
  await button(page, 'Bottle').click()
  await page.getByRole('switch', { name: 'Newborn mode' }).click()
  await button(page, 'End').click()
  const date = page.getByLabel('Date and time')
  await date.fill('2026-01-05T09:25')
  await page.getByLabel('End time · Optional').fill('2026-01-05T09:40')
  await button(page, 'Nursing').click()
  await expect(start).toHaveValue('2026-01-05T09:25')
  await expect(page.getByLabel('End', { exact: true })).toHaveValue('2026-01-05T09:40')
  await button(page, 'Bottle').click()
  await expect(date).toHaveValue('2026-01-05T09:25')
  // A cleared end stays cleared.
  await page.getByLabel('End time · Optional').clear()
  await button(page, 'Nursing').click()
  await expect(button(page, 'Timer')).toHaveAttribute('aria-pressed', 'true')
  await button(page, 'Bottle').click()
  await expect(page.getByLabel('End time · Optional')).toHaveValue('')
  await button(page, 'Close').click()
  await button(page, 'Discard').click()

  // The start a new bottle shows stays with its end.
  await button(page, 'Feed').click()
  await button(page, 'Bottle').click()
  await page.getByRole('switch', { name: 'Newborn mode' }).click()
  await button(page, 'End').click()
  const shown = await date.inputValue()
  await page.getByLabel('End time · Optional').fill('2099-01-05T09:40')
  await button(page, 'Nursing').click()
  await expect(start).toHaveValue(shown)
  await button(page, 'Close').click()
  await button(page, 'Discard').click()

  // An emptied timer start leaves the suggestion for the other timing alone.
  await button(page, 'Sleep').click()
  await start.clear()
  await button(page, 'Start & end').click()
  await expect(start).not.toHaveValue('')
  await button(page, 'Close').click()
  await button(page, 'Discard').click()

  // An end that was put back is no change, wherever it went in between.
  const ended = await store(page, familyServer, { kind: 'feed', method: 'bottle', amountMl: 80, note: 'Ended bottle', start: now - 40 * minute, end: now - 30 * minute })
  await button(page, 'Journal').click()
  await open(page, 'Ended bottle')
  const end = page.getByLabel('End time · Optional')
  const original = await end.inputValue()
  await end.fill('2026-01-05T09:40')
  await button(page, 'Nursing').click()
  await button(page, 'Bottle').click()
  await end.fill(original)
  await button(page, 'Close').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  expect((await stored(page, ended)).version).toBe(1)
  await button(page, 'Today').click()

  // Only trying things out leaves nothing to ask about.
  await button(page, 'Feed').click()
  for (const name of ['Start & end', 'Bottle', 'Nursing', 'Timer', 'Close']) await button(page, name).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
})

test('a retry after a lost response repeats the same entry', async ({ page, familyServer }) => {
  await setup(page, familyServer, 'metric')
  const headers = { Origin: familyServer.origin }
  const newborn = (enabled: boolean) => page.request.put('/api/nl/newborn', { headers, data: { enabled } })
  await newborn(true)
  await page.goto('/')
  await button(page, 'Feed').click()
  await button(page, 'Bottle').click()
  await page.getByLabel('Amount (ml)').fill('60')
  await page.getByLabel('Next feed after').selectOption('180')
  await page.evaluate(() => {
    const send = window.fetch
    window.fetch = async (...args) => {
      const result = await send(...args)
      if (!result.url.endsWith('/api/nl/entries')) return result
      window.fetch = send
      throw Error('Network lost after save')
    }
  })
  await button(page, 'Save feed').click()
  await expect(page.getByRole('alert')).toContainText('Can’t reach')
  // Meanwhile another caregiver turns newborn mode off.
  await newborn(false)
  await expect(page.getByRole('switch', { name: 'Newborn mode' })).not.toBeChecked()
  await button(page, 'Save feed').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  const state: State = await (await page.request.get('/api/nl/state')).json()
  expect(state.entries).toHaveLength(1)
})

test('Enter saves, and never stops a timer or deletes an entry', async ({ page, familyServer }) => {
  await setup(page, familyServer, 'metric')
  const now = Date.now()
  const running = await store(page, familyServer, { kind: 'feed', method: 'bottle', amountMl: 50, running: true, note: 'Slow bottle', start: now - 20 * minute })
  const milestone = await store(page, familyServer, { kind: 'milestone', title: 'First smile', note: 'Big day', start: now - 60 * minute })
  await page.goto('/')
  await button(page, 'Journal').click()
  await open(page, 'Slow bottle')
  await page.getByLabel('Amount (ml)').fill('70')
  await page.getByLabel('Amount (ml)').press('Enter')
  await expect(page.getByRole('dialog')).toHaveCount(0)
  expect(await stored(page, running)).toMatchObject({ amountMl: 70, running: true })
  await open(page, 'Slow bottle')
  await button(page, 'Stop & save').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  expect((await stored(page, running)).end).toBeGreaterThan(now)

  await open(page, 'Big day')
  const title = page.getByLabel('Milestone', { exact: true })
  await title.fill('First laugh')
  // Each question takes the focus, also when one follows the other.
  await page.keyboard.press('Escape')
  await expect(button(page, 'Keep editing')).toBeFocused()
  await button(page, 'Keep editing').click()
  await button(page, 'Delete entry').click()
  await expect(button(page, 'Keep entry')).toBeFocused()
  await expect(button(page, 'Keep entry')).toHaveAccessibleDescription(/^Delete this entry/)
  await page.keyboard.press('Escape')
  await expect(button(page, 'Keep editing')).toBeFocused()
  await button(page, 'Keep editing').click()
  await button(page, 'Delete entry').click()
  await title.press('Enter')
  await expect(button(page, 'Keep entry')).toBeVisible()
  await button(page, 'Close').click()
  await button(page, 'Keep editing').click()
  await expect(button(page, 'Save changes')).toBeVisible()
  await title.press('Enter')
  await expect(page.getByRole('dialog')).toHaveCount(0)
  expect((await stored(page, milestone)).title).toBe('First laugh')
})

test('a feed follows the family schedule unless it is changed in the form', async ({ page, familyServer }) => {
  await setup(page, familyServer, 'metric')
  const headers = { Origin: familyServer.origin }
  const now = Date.now()
  await store(page, familyServer, { kind: 'feed', method: 'bottle', amountMl: 50, start: now - 180 * minute, nextFeed: { from: 'start', minutes: 120 } })
  expect((await page.request.put('/api/nl/newborn', { headers, data: { enabled: true } })).ok()).toBe(true)
  await page.goto('/')
  const sent: Record<string, unknown>[] = []
  page.on('request', request => { if (request.method() === 'POST' && request.url().endsWith('/api/nl/entries')) sent.push(request.postDataJSON()) })
  for (const change of [false, true]) {
    await button(page, 'Feed').click()
    await expect(page.getByRole('switch', { name: 'Newborn mode' })).toBeChecked()
    await button(page, 'Bottle').click()
    await page.getByLabel('Amount (ml)').fill('60')
    const interval = page.getByLabel('Next feed after')
    await interval.selectOption('180')
    // Taken back, it is no choice.
    if (!change) await interval.selectOption('120')
    await button(page, 'Save feed').click()
    await expect(page.getByRole('dialog')).toHaveCount(0)
  }
  expect(sent.map(entry => entry.nextFeed)).toEqual([undefined, { from: 'start', minutes: 180 }])
  const state: State = await (await page.request.get('/api/nl/state')).json()
  expect(state.entries.map(e => e.nextFeed?.minutes)).toEqual([180, 120, 120])
  expect(state.newborn).toEqual({ enabled: true, from: 'start', minutes: 180 })
})

test('a retry shows the schedule it sends', async ({ page, familyServer }) => {
  await setup(page, familyServer, 'metric')
  await page.goto('/')
  await button(page, 'Feed').click()
  await button(page, 'Bottle').click()
  await page.getByLabel('Amount (ml)').fill('60')
  await page.getByRole('switch', { name: 'Newborn mode' }).click()
  await page.evaluate(() => {
    const send = window.fetch
    window.fetch = async (...args) => {
      if (!String(args[0]).endsWith('/api/nl/entries')) return send(...args)
      window.fetch = send
      throw Error('Network lost before the save')
    }
  })
  await button(page, 'Save feed').click()
  await expect(page.getByRole('alert')).toContainText('Can’t reach')
  // Meanwhile another caregiver logs an earlier feed with a longer interval.
  await store(page, familyServer, {
    kind: 'feed', method: 'bottle', amountMl: 50, start: Date.now() - 60 * minute, nextFeed: { from: 'start', minutes: 180 }, newbornEnabled: true,
  } as Omit<EntryInput, 'id'>)
  await expect(page.locator('.next-feed')).toBeAttached()
  await expect(page.getByLabel('Next feed after')).toHaveValue('120')
  await button(page, 'Save feed').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
  const state: State = await (await page.request.get('/api/nl/state')).json()
  expect(state.newborn).toEqual({ enabled: true, from: 'start', minutes: 120 })
})

test.describe('the hour that repeats when clocks go back', () => {
  test.use({ timezoneId: 'America/Denver' })
  test('keeps suggested and picked times', async ({ page, familyServer }) => {
    await setup(page, familyServer, 'metric')
    // The second 1:30 of that night.
    const now = Date.UTC(2026, 10, 1, 8, 30)
    await page.clock.setFixedTime(now)
    await page.goto('/')
    const saved = async () => (await (await page.request.get('/api/nl/state')).json() as State).entries[0]
    await button(page, 'Feed').click()
    await button(page, 'Start & end').click()
    await button(page, 'Save feed').click()
    await expect(page.getByRole('dialog')).toHaveCount(0)
    expect(await saved()).toMatchObject({ start: now - 10 * minute, end: now })
    // An hour ago the clock said 1:30 too.
    await button(page, 'Sleep').click()
    await button(page, 'Start & end').click()
    await button(page, 'Save sleep').click()
    await expect(page.getByRole('dialog')).toHaveCount(0)
    const state: State = await (await page.request.get('/api/nl/state')).json()
    expect(state.entries.find(e => e.kind === 'sleep')).toMatchObject({ start: now - 60 * minute, end: now })
    await button(page, 'Diaper').click()
    await page.getByLabel('Date and time').fill('2026-11-01T01:25')
    await button(page, 'Save diaper').click()
    await expect(page.getByRole('dialog')).toHaveCount(0)
    expect(await saved()).toMatchObject({ kind: 'diaper', start: now - 5 * minute })
  })
})

test('nothing can be typed into a form that is being saved', async ({ page, familyServer }) => {
  await setup(page, familyServer, 'metric')
  await page.goto('/')
  await button(page, 'Milestone').click()
  const title = page.getByLabel('Milestone', { exact: true })
  await title.fill('Kept')
  await page.evaluate(() => {
    const send = window.fetch
    window.fetch = async (...args) => {
      await new Promise(resolve => { Object.assign(window, { finishSaving: resolve }) })
      window.fetch = send
      return new Response(JSON.stringify({ error: 'Temporary server error.' }), { status: 500, headers: { 'Content-Type': 'application/json' } })
    }
  })
  await title.press('Enter')
  await expect(page.getByText('Saving…')).toBeVisible()
  await page.keyboard.type('Lost')
  await page.evaluate(() => (window as unknown as { finishSaving: () => void }).finishSaving())
  await expect(page.getByRole('alert')).toContainText('Temporary server error.')
  await expect(title).toHaveValue('Kept')
  // The cursor is back where it was.
  await expect(title).toBeFocused()
  await title.fill('Kept after all')
  await button(page, 'Save milestone').click()
  await expect(page.getByRole('dialog')).toHaveCount(0)
})

test('closing a form asks before it drops changes', async ({ page, familyServer }) => {
  await setup(page, familyServer, 'metric')
  await page.goto('/')
  const dialog = page.getByRole('dialog')
  // Nothing entered, nothing to ask.
  await button(page, 'Milestone').click()
  await button(page, 'Close').click()
  await expect(dialog).toHaveCount(0)

  await button(page, 'Milestone').click()
  const notes = dialog.getByLabel('Notes')
  await notes.fill('Rolled over twice')
  await button(page, 'Close').click()
  await expect(dialog).toContainText('Discard changes?')
  await expect(button(page, 'Keep editing')).toBeFocused()
  // Browsers let a second Escape or Back close a dialog without asking the page.
  for (let i = 0; i < 3; i++) await page.keyboard.press('Escape')
  await expect(dialog).toBeVisible()
  await expect(dialog).toContainText('Discard changes?')
  await expect(button(page, 'Keep editing')).toBeFocused()
  await expect(button(page, 'Keep editing')).toHaveAccessibleDescription(/^Discard changes\?/)
  await button(page, 'Keep editing').click()
  await expect(button(page, 'Save milestone')).toBeFocused()
  await expect(notes).toHaveValue('Rolled over twice')
  // Going on without answering brings the usual buttons back too.
  await button(page, 'Close').click()
  await notes.click()
  await expect(button(page, 'Save milestone')).toBeVisible()
  await button(page, 'Close').click()
  await dialog.getByLabel('Milestone', { exact: true }).fill('Rolled over')
  await expect(button(page, 'Save milestone')).toBeVisible()
  await dialog.getByLabel('Milestone', { exact: true }).clear()
  // A photo that was added and removed again is no change.
  await dialog.getByLabel('Add a photo').setInputFiles('public/icon-192.png')
  await button(page, 'Remove photo').click()
  // Cancelling the photo picker sends a bubbling cancel event.
  await dialog.locator('input[type=file]').evaluate(input => input.dispatchEvent(new Event('cancel', { bubbles: true })))
  await expect(button(page, 'Save milestone')).toBeVisible()
  // Typing it back out leaves nothing to lose.
  await notes.clear()
  await button(page, 'Close').click()
  await expect(dialog).toHaveCount(0)

  // An unfinished number counts too.
  await button(page, 'More').click()
  await button(page, 'Growth').click()
  await dialog.getByLabel('Weight (kg)').pressSequentially('12e')
  await button(page, 'Close').click()
  await button(page, 'Discard').click()

  // A field that appears by itself is no change either.
  await button(page, 'Feed').click()
  await page.request.put('/api/nl/newborn', { headers: { Origin: familyServer.origin }, data: { enabled: true } })
  await page.getByLabel('Next feed after').selectOption('custom')
  await expect(page.getByLabel('Interval in minutes')).toBeVisible()
  await button(page, 'Close').click()
  await expect(dialog).toHaveCount(0)
  await page.request.put('/api/nl/newborn', { headers: { Origin: familyServer.origin }, data: { enabled: false } })
  await expect(page.locator('.next-feed')).toHaveCount(0)

  // Moving a switch there and back is no change either.
  await button(page, 'Feed').click()
  await page.getByRole('switch', { name: 'Newborn mode' }).click()
  await button(page, 'End').click()
  await button(page, 'Start').click()
  await page.getByRole('switch', { name: 'Newborn mode' }).click()
  await button(page, 'Close').click()
  await expect(dialog).toHaveCount(0)

  await button(page, 'Diaper').click()
  await button(page, 'Dirty').click()
  await page.keyboard.press('Escape')
  await button(page, 'Discard').click()
  await expect(dialog).toHaveCount(0)
  const state: State = await (await page.request.get('/api/nl/state')).json()
  expect(state.entries).toEqual([])
  // The next form opens as usual.
  await button(page, 'Diaper').click()
  await expect(button(page, 'Wet')).toHaveAttribute('aria-pressed', 'true')
})

test('Backups can be tried again when its status does not load', async ({ page, familyServer }) => {
  await setup(page, familyServer, 'metric')
  await page.goto('/')
  await button(page, 'Family').click()
  await page.evaluate(() => {
    const send = window.fetch
    window.fetch = async (...args) => {
      if (!String(args[0]).endsWith('/api/nl/backups')) return send(...args)
      await new Promise(resolve => { Object.assign(window, { failLoading: resolve }) })
      window.fetch = send
      return new Response(JSON.stringify({ error: 'Temporary server error.' }), { status: 500, headers: { 'Content-Type': 'application/json' } })
    }
  })
  await button(page, 'Backups').click()
  // Nothing is being backed up yet.
  await expect(button(page, 'Back up now')).toBeDisabled()
  await page.evaluate(() => (window as unknown as { failLoading: () => void }).failLoading())
  await expect(page.getByRole('alert')).toContainText('Temporary server error.')
  await expect(button(page, 'Back up now')).toBeDisabled()
  await button(page, 'Try again').click()
  await expect(page.getByRole('dialog')).toContainText('No backup saved yet')
  await expect(page.getByRole('alert')).toHaveCount(0)
  await expect(button(page, 'Try again')).toHaveCount(0)
  await expect(button(page, 'Back up now')).toBeEnabled()
})

test('charts use the color of their activity', async ({ page }) => {
  await page.goto('/#demo')
  const color = (name: string) => page.evaluate(token => {
    const probe = document.body.appendChild(document.createElement('i'))
    probe.style.color = `var(--${token})`
    const value = getComputedStyle(probe).color
    probe.remove()
    return value
  }, name)
  await button(page, 'Today').click()
  await button(page, 'More').click()
  await button(page, 'Tummy time').click()
  await button(page, 'Start & end').click()
  await button(page, 'Save tummy time').click()
  await button(page, 'Trends').click()
  await page.getByLabel('Care metric').selectOption('tummyMs')
  await expect(page.locator('.ins-bar[aria-pressed=true] > span').first()).toHaveCSS('background-color', await color('pump'))
  await button(page, 'Growth').click()
  await expect(page.locator('.ins-line')).toHaveCSS('color', await color('pump'))
})
