// Golden cases produced by the shared TypeScript code. The Swift and Kotlin
// ports must return the same values, so a change here fails their tests.
import type { Entry, EntryInput, FeedTiming, NewbornMode, State, Units } from '../../shared/types.ts'

export const zone = 'America/New_York'
const minute = 60_000
const hour = 60 * minute
const day = 24 * hour

export async function buildFixtures(): Promise<Record<string, unknown>> {
  const previousZone = process.env.TZ
  process.env.TZ = zone
  try { return await build() } finally {
    if (previousZone === undefined) delete process.env.TZ
    else process.env.TZ = previousZone
  }
}

async function build() {
  const format = await import('../../shared/format.ts')
  const analytics = await import('../../shared/analytics.ts')
  const newborn = await import('../../shared/newborn.ts')
  const pairing = await import('../../shared/pairing.ts')
  const { labels, since, summary } = await import('../../shared/summary.ts')
  const { demoState } = await import('../../src/demo.ts')
  const { entryLimits, kinds, plannedKinds, timedKinds } = await import('../../shared/types.ts')
  const { reminderMinutes } = await import('../../shared/notifications.ts')

  const both: Units[] = ['us', 'metric']
  const cases = <A extends unknown[], R>(fn: (...args: A) => R, list: A[]) =>
    list.map(args => ({ args: args.map(a => a === undefined ? null : a), expected: fn(...args) ?? null }))
  const withUnits = (values: number[]) => values.flatMap(v => both.map(u => [v, u] as [number, Units]))

  const at = (iso: string) => new Date(iso).getTime() // Local to the fixture zone.
  const now = at('2026-11-02T14:20:30')

  const volumes = [0.1, 1, 14.787, 30, 59.147, 74, 88.5, 90, 118.294, 120, 473.176, 5000]
  const grams = [28.35, 453.592, 2500, 3175.15, 3407.85, 4490, 6803.886, 9999.99]
  const lengths = [0.5, 34.4, 37, 50.8, 55, 61.25]
  const temps = [35.5, 36.6, 37, 37.777, 38.05, 40]

  const formatting = {
    round: cases(format.round, [[1.25, 1], [1.35, 1], [2.675, 2], [1.005, 2], [0.5, 0], [1.5, 0], [2.5, 0], [-1.25, 1], [123.456, 3], [0.0005, 3]]),
    volume: cases(format.volume, withUnits(volumes)),
    weight: cases(format.weight, withUnits(grams)),
    length: cases(format.length, withUnits(lengths)),
    temperature: cases(format.temperature, withUnits(temps)),
    volumeToDisplay: cases((v: number, u: Units) => format.volumeToDisplay(v, u), withUnits(volumes)),
    volumeFromDisplay: cases(format.volumeFromDisplay, [[2.5, 'us', undefined], [4, 'us', undefined], [90, 'metric', undefined], [2.5, 'us', 74], [2.5, 'us', 73.9], [3.04, 'us', 90], [3, 'us', 74], [80, 'metric', 74]]),
    weightToForm: cases(format.weightToForm, withUnits(grams)),
    weightFromForm: cases(format.weightFromForm, [
      [{ lb: 7, oz: 8.2 }, 'us', undefined], [{ lb: 7 }, 'us', undefined], [{ oz: 9 }, 'us', undefined], [{}, 'us', undefined],
      [{ kg: 3.405 }, 'metric', undefined], [{}, 'metric', undefined], [{ lb: 9, oz: 14.38 }, 'us', 4490], [{ kg: 3.40785 }, 'metric', 3407.85],
      [{ lb: 10, oz: 1 }, 'us', 4490], [{ kg: 3.5 }, 'metric', 3407.85],
      // Weights that adding up pounds and ounces misses by a rounding error.
      [{ lb: 1, oz: 2.24 }, 'us', 517], [{ lb: 6, oz: 12.04 }, 'us', 3063], [{ lb: 6, oz: 12.044 }, 'us', 3062.9], [{ oz: 14.11 }, 'us', 400],
    ]),
    lengthToDisplay: cases((v: number, u: Units) => format.lengthToDisplay(v, u), withUnits(lengths)),
    lengthFromDisplay: cases(format.lengthFromDisplay, [[20, 'us', undefined], [21.65, 'us', 55], [21.65, 'us', undefined], [55, 'metric', undefined], [22, 'us', 55], [56, 'metric', 55]]),
    temperatureToDisplay: cases(format.temperatureToDisplay, withUnits(temps)),
    temperatureFromDisplay: cases(format.temperatureFromDisplay, [[98.6, 'us', undefined], [100.4, 'us', undefined], [37.5, 'metric', undefined], [97.88, 'us', 36.6], [99, 'us', 36.6], [38, 'metric', 36.6]]),
    duration: cases(format.duration, [0, 1, 59_999, minute, 59 * minute, hour, hour + minute, 90 * minute, 25 * hour, -5].map(v => [v])),
    reminderInterval: cases(format.reminderInterval, reminderMinutes.map(v => [v])),
    elapsed: cases(format.elapsed, [-1, 0, 999, 1000, 61_000, hour, 27 * hour + 5 * minute + 9000].map(v => [v])),
    dateKey: cases(format.dateKey, [now, at('2026-03-08T01:59:00'), at('2026-03-08T03:01:00'), at('2026-11-01T00:30:00'), at('2026-12-31T23:59:59')].map(v => [v])),
    age: cases(format.age, [
      ['2026-11-02', now], ['2026-11-01', now], ['2026-10-20', now], ['2026-10-19', now], ['2026-08-11', now], ['2026-08-10', now],
      ['2026-07-02', now], ['2026-07-03', now], ['2025-11-02', now], ['2026-11-03', now], ['2024-02-29', at('2025-02-28T09:00:00')],
    ]),
    since: cases(since, [[now - 30_000, now], [now - minute, now], [now - 95 * minute, now], [now - day, now], [now - 3 * day - hour, now]]),
    localDay: cases(analytics.localDay, [[now, 0], [now, -1], [now, 1], [at('2026-03-09T10:00:00'), -1], [at('2026-11-01T12:00:00'), 1], [at('2026-03-31T10:00:00'), -31]]),
  }

  // ---- Entries -------------------------------------------------------------

  let serial = 0
  const id = () => `00000000-0000-4000-8000-${String(++serial).padStart(12, '0')}`
  const entry = (data: Partial<EntryInput> & Pick<EntryInput, 'kind' | 'start'>, author = 'm1', updatedBy = author): Entry =>
    ({ id: id(), author, updatedBy, version: updatedBy === author ? 1 : 2, hasPhoto: false, ...data }) as Entry

  const samples: Entry[] = [
    entry({ kind: 'feed', method: 'nursing', side: 'left', start: now - hour, end: now - 40 * minute }),
    entry({ kind: 'feed', method: 'nursing', side: 'both', start: now - 5 * minute, running: true }),
    entry({ kind: 'feed', method: 'bottle', milk: 'breast', amountMl: 90, start: now }),
    entry({ kind: 'feed', method: 'bottle', milk: 'formula', amountMl: 118.294, start: now, end: now + 12 * minute }),
    entry({ kind: 'feed', method: 'bottle', amountMl: 60, start: now }),
    entry({ kind: 'feed', method: 'solids', food: 'Avocado, 2 teaspoons', start: now }),
    entry({ kind: 'diaper', diaper: 'both', color: 'Mustard', start: now }),
    entry({ kind: 'diaper', diaper: 'dry', start: now }),
    entry({ kind: 'sleep', start: now - 3 * hour, end: now - hour - 25 * minute }),
    entry({ kind: 'sleep', start: now, running: true }),
    entry({ kind: 'pump', side: 'both', amountMl: 88, start: now, end: now + 15 * minute }),
    entry({ kind: 'pump', side: 'right', start: now, running: true }),
    entry({ kind: 'growth', weightG: 4490, lengthCm: 55, headCm: 37, start: now }),
    entry({ kind: 'growth', headCm: 36.35, start: now }),
    entry({ kind: 'temperature', tempC: 37.777, start: now }),
    entry({ kind: 'tummy', start: now, end: now + 6 * minute }),
    entry({ kind: 'medicine', title: 'Vitamin D', dose: '1 drop', start: now }),
    entry({ kind: 'vaccine', title: 'Hepatitis B', start: now }),
    entry({ kind: 'milestone', title: 'First smile', start: now }),
    entry({ kind: 'visit', title: 'Well-baby checkup', start: now + 3 * day }),
    entry({ kind: 'note', note: 'Fresh bottles', start: now }),
  ]
  const summaries = { labels, cases: samples.flatMap(e => both.map(units => ({ entry: e, units, expected: summary(e, units) }))) }

  // ---- Newborn schedule ----------------------------------------------------

  const timings: FeedTiming[] = [{ from: 'start', minutes: 120 }, { from: 'end', minutes: 150 }]
  const feeds = [undefined, { start: now - hour }, { start: now - hour, end: now - 40 * minute }, { start: now - hour, running: true }]
  const off: NewbornMode = { enabled: false, from: 'start', minutes: 120 }
  const on: NewbornMode = { enabled: true, from: 'end', minutes: 180 }
  const care = [null, { start: now - hour, end: null, running: false }, { start: now - hour, end: now - 30 * minute, running: false }, { start: now - hour, end: null, running: true }]
  const schedule = {
    nextFeedAt: timings.flatMap(timing => feeds.map(feed => ({ timing, feed: feed ?? null, expected: newborn.nextFeedAt(timing, feed) ?? null }))),
    effectiveNewborn: [undefined, {}, { nextFeed: timings[1] }].map(feed => ({ stored: off, feed: feed ?? null, expected: newborn.effectiveNewborn(off, feed) })),
    isEarlierFeed: [
      ...[now - 2 * day, now, now + day].map(start => ({ entries: samples, id: 'new', start })),
      // Editing the latest feed itself never counts as an earlier feed.
      { entries: samples.slice(0, 1), id: samples[0]!.id, start: now - 2 * day }, { entries: samples.slice(0, 1), id: 'new', start: now - 2 * day },
    ].map(params => ({ ...params, expected: newborn.isEarlierFeed(params.entries, params.id, params.start) })),
    prepareFeedWrite: [
      { stored: off }, { stored: on }, { stored: off, newbornEnabled: true }, { stored: on, newbornEnabled: false },
      { stored: on, priorLatest: { nextFeed: timings[0] } }, { stored: off, previous: { nextFeed: timings[1] } },
      { stored: on, entry: { nextFeed: timings[0] } },
    ].map(params => {
      const { entry: result, settingsToSave } = newborn.prepareFeedWrite({ entry: {}, ...params } as Parameters<typeof newborn.prepareFeedWrite>[0])
      return { ...params, expected: { nextFeed: result.nextFeed ?? null, settingsToSave: settingsToSave ?? null } }
    }),
    finalizeFeedSchedule: [
      { entry: { id: 'b', nextFeed: timings[1] }, stored: on, priorLatest: { id: 'a' }, isNewest: true },
      { entry: { id: 'b', nextFeed: timings[1] }, stored: on, priorLatest: { id: 'a', nextFeed: timings[0] }, isNewest: true },
      { entry: { id: 'b', nextFeed: timings[1] }, stored: on, isNewest: false },
      { entry: { id: 'b' }, stored: on, isNewest: true },
      { entry: { id: 'a', nextFeed: timings[1] }, stored: on, priorLatest: { id: 'a' }, isNewest: true },
    ].map(params => {
      const result = newborn.finalizeFeedSchedule<{ id: string, nextFeed?: FeedTiming }>(params)
      return { ...params, expected: { settingsToSave: result.settingsToSave ?? null, backfillPriorFeed: result.backfillPriorFeed ?? null } }
    }),
    reminderDueAt: (['feed', 'diaper'] as const).flatMap(kind => care.flatMap(lastCare => [
      { kind, newborn: { enabled: false }, lastCare, deviceMinutes: 0 },
      { kind, newborn: { enabled: false }, lastCare, deviceMinutes: 180 },
      { kind, newborn: { enabled: true, due: now + hour }, lastCare, deviceMinutes: 180 },
      { kind, newborn: { enabled: true, due: now + hour }, lastCare, deviceMinutes: 0 },
      { kind, newborn: { enabled: true }, lastCare, deviceMinutes: 180 }, // Waiting for a running feed to end.
    ])).map(params => ({ ...params, expected: newborn.reminderDueAt(params) ?? null })),
  }

  // ---- Pairing -------------------------------------------------------------

  const code = 'ABCD-EFGH-JKLM-NP23'
  const accepted: [string, string][] = [
    ['https://family.example', `#setup=${code}`], ['https://family.example', `#join=${code}`],
    ['https://family.example:9443', `#join=${code}&as=caregiver`], ['https://nas.tail1234.ts.net', `#join=${code}&as=device`],
    ['http://127.0.0.1:9182', `#setup=${code}`], ['http://localhost:9182', `#join=${code}`],
  ]
  const links = {
    code,
    accepted: accepted.map(([origin, fragment]) => {
      const text = origin + '/' + fragment
      const expected = pairing.readPairing(text, origin)
      if (!expected) throw new Error('Expected a pairing link: ' + text)
      return { text, origin, ...expected }
    }),
    // Native apps read the server address from the link, so anything unusual is refused.
    rejected: [
      '', 'https://family.example', code, `https://family.example/path#join=${code}`, `https://family.example/?x=1#join=${code}`,
      `http://family.example/#join=${code}`, `https://user:pass@family.example/#join=${code}`, `ftp://family.example/#join=${code}`,
      'https://family.example/#join=ABCD-EFGH-IJKL-MN01', `https://family.example/#setup=${code}&as=device`,
      `https://family.example/#join=${code}&as=owner`, `https://family.example/#join=${code}&extra=1`, `https:///#join=${code}`,
      `https://family.example/#join=${code.toLowerCase()}`, `javascript:alert(1)#join=${code}`,
    ],
    built: (['setup', 'caregiver', 'device'] as const).map(kind => ({ origin: 'https://family.example', kind, code, expected: pairing.pairingLink('https://family.example', { kind, code }) })),
  }

  // ---- Analytics -----------------------------------------------------------

  const demo = (time: number): State => {
    const state = demoState(time)
    return { ...state, entries: state.entries.map(e => ({ ...e, id: id() }) as Entry) }
  }
  const nights = (time: number) => Array.from({ length: 6 }, (_, i) => {
    const start = analytics.localDay(time, -1 - i) + (19 * 60 + 30 + i % 3 * 10) * minute
    return entry({ kind: 'sleep', start, end: start + 150 * minute })
  })
  const spring = at('2026-03-09T09:15:00')
  const evening = at('2026-10-20T18:40:00')
  const live = demo(now)
  const scenarios: { name: string, now: number, entries: Entry[] }[] = [
    { name: 'empty', now, entries: [] },
    { name: 'demo across the autumn clock change', now, entries: live.entries },
    { name: 'demo across the spring clock change', now: spring, entries: demo(spring).entries },
    { name: 'sleeping now', now, entries: [entry({ kind: 'sleep', start: now - 20 * minute, running: true }), ...live.entries] },
    { name: 'stale sleep', now, entries: [entry({ kind: 'sleep', start: now - 10 * hour, end: now - 8 * hour })] },
    { name: 'bedtime window', now: evening, entries: [entry({ kind: 'sleep', start: evening - 4 * hour, end: evening - 2 * hour }), ...nights(evening)] },
    { name: 'overlapping sleeps and running timers', now, entries: [
      entry({ kind: 'sleep', start: now - 5 * hour, end: now - 3 * hour }), entry({ kind: 'sleep', start: now - 4 * hour, end: now - 2 * hour }, 'm2'),
      entry({ kind: 'sleep', start: analytics.localDay(now) - hour, end: analytics.localDay(now) + 2 * hour }),
      entry({ kind: 'feed', method: 'nursing', side: 'left', start: now - 10 * minute, running: true }),
      entry({ kind: 'tummy', start: now - 7 * minute, running: true }),
      entry({ kind: 'visit', title: 'Checkup', start: now + 2 * day }),
    ] },
    { name: 'care across midnight with notes', now, entries: [
      entry({ kind: 'feed', method: 'nursing', side: 'right', note: 'Sleepy feed', start: analytics.localDay(now) - 12 * minute, end: analytics.localDay(now) + 9 * minute }),
      entry({ kind: 'tummy', start: analytics.localDay(now, -2) - 4 * minute, end: analytics.localDay(now, -2) + 3 * minute }),
      entry({ kind: 'diaper', diaper: 'dirty', note: 'Rash cream', start: now - 26 * hour }), entry({ kind: 'diaper', diaper: 'wet', start: now - 27 * hour }),
      entry({ kind: 'feed', method: 'bottle', amountMl: 45, start: analytics.localDay(now, -1) + 5 * minute }),
      entry({ kind: 'medicine', title: 'Vitamin D', start: now - 50 * hour }), entry({ kind: 'growth', weightG: 4100, start: now - 74 * hour }),
    ] },
    { name: 'every kind', now, entries: samples },
  ]
  const analysis = {
    baby: { name: 'Riley', birthDate: '2026-02-01', units: 'us' },
    scenarios: scenarios.map(({ name, now, entries }) => {
      const baby = { birthDate: '2026-02-01' }
      const bounds = analytics.reportBounds(entries, baby, now)
      const ids = (list: Entry[]) => list.map(e => e.id)
      return {
        name, now, entries,
        today: analytics.dailyTotals(entries, now, now, now),
        fortnight: analytics.dailyTotals(entries, analytics.localDay(now, -13), now, now),
        estimate: analytics.sleepEstimate(entries, now),
        bounds,
        reports: [[bounds.defaultFrom, bounds.today], [bounds.defaultFrom, format.dateKey(analytics.localDay(now, -1))], [format.dateKey(analytics.localDay(now, -2)), format.dateKey(analytics.localDay(now, -2))], [bounds.today, bounds.today], [bounds.today, bounds.defaultFrom], ['2020-01-01', bounds.today], ['', bounds.today]].map(([from, through]) => {
          const report = analytics.buildReport(entries, baby, from!, through!, now)
          return {
            from, through, valid: report.valid,
            // An invalid range has no dates to compare.
            expected: report.valid ? { start: report.start, end: report.end, total: report.total, days: report.days.length,
              growth: ids(report.growth), medical: ids(report.medical), notes: ids(report.notes), active: report.active } : null,
          }
        }),
      }
    }),
    axes: [
      { values: [0, 3, 8, 6], options: { zero: true, integer: true } }, { values: [0, 0, 1], options: { zero: true, integer: true } },
      { values: [0, 12.5, 22.31], options: { zero: true } }, { values: [8.2, 8.9, 9.9], options: {} }, { values: [55], options: {} },
      { values: [34.4, 35.05, 37], options: {} }, { values: [0, 0.4], options: { zero: true } },
    ].map(({ values, options }) => {
      const axis = analytics.computeAxis(values, options)
      return { values, options, ticks: axis.ticks, percents: values.map(axis.percent) }
    }),
  }

  const me = { id: 'm1', name: 'Sam', owner: true, revoked: false }
  const state: State = {
    baby: { name: 'Riley', birthDate: '2026-09-20', units: 'us' }, newborn: on, pushEnabled: false, me,
    members: [me, { id: 'm2', name: 'Alex', owner: false, revoked: false }, { id: 'm3', name: 'Pat', owner: false, revoked: true }],
    entries: [...samples].sort((a, b) => b.start - a.start), revision: 42,
  }
  const demoTime = at('2026-06-10T10:00:00')
  const demoSource = demoState(demoTime)
  return {
    formatting, summaries, newborn: schedule, pairing: links, analytics: analysis, state,
    // The native demo family must match the web demo entry for entry. Random ids are left out.
    demo: { now: demoTime, state: { ...demoSource, entries: demoSource.entries.map(({ id: _, ...rest }) => rest) } },
    constants: { zone, kinds, timedKinds, plannedKinds, entryLimits, reminderMinutes, defaultNewborn: newborn.defaultNewborn, reminderGraceMs: newborn.reminderGraceMs },
  }
}
