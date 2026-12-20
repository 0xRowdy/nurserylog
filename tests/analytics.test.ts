import { strict as assert } from 'node:assert'
import { test } from 'node:test'
import { buildReport, computeAxis, dailyTotals, localDay, sleepEstimate } from '../shared/analytics.ts'
import type { Entry, Kind } from '../shared/types.ts'

const min = 60_000
const hour = 60 * min
const at = (day: number, h: number, m = 0) => new Date(2026, 1, day, h, m).getTime()
const entry = <K extends Kind>(kind: K, start: number, data: Partial<Extract<Entry, { kind: K }>> = {}): Extract<Entry, { kind: K }> => ({
  kind, start, id: String(start), author: 'a', updatedBy: 'a', hasPhoto: false, version: 1, ...data,
} as Extract<Entry, { kind: K }>)
const sleep = (start: number, end: number) => entry('sleep', start, { end })

test('sleep is split at midnight, overlapping logs count once, and live timers stop at now', () => {
  const entries = [
    sleep(at(1, 23), at(2, 1)),
    sleep(at(1, 23, 30), at(2, 1, 30)),
    entry('sleep', at(2, 2), { running: true }),
    entry('tummy', at(1, 23, 55), { end: at(2, 0, 4) }),
    entry('feed', at(1, 23, 50), { method: 'nursing', end: at(2, 0, 7) }),
  ]
  const { days, total } = dailyTotals(entries, at(1, 12), at(2, 12), at(2, 3))
  assert.deepEqual(days.map(d => d.sleepMs), [hour, 2.5 * hour])
  assert.deepEqual(days.map(d => d.tummyMs), [5 * min, 4 * min])
  assert.deepEqual(days.map(d => d.nursingMs), [10 * min, 7 * min])
  assert.deepEqual(days.map(d => d.nursing), [1, 0])
  assert.equal(total.sleepMs, 3.5 * hour)
  assert.equal(dailyTotals(entries, at(2, 0), at(2, 0), at(2, 3)).total.sleepMs, 2.5 * hour)
})

test('daily totals count a mixed change once and keep bottle and pump volume separate', () => {
  const now = at(5, 7)
  const entries = [
    entry('diaper', now, { diaper: 'both' }),
    entry('diaper', now, { diaper: 'wet' }),
    entry('diaper', now + 1, { diaper: 'dry' }),
    entry('feed', at(5, 0), { method: 'bottle', amountMl: 45 }),
    entry('feed', at(4, 23, 59), { method: 'bottle', amountMl: 105 }),
    entry('feed', now, { method: 'solids' }),
    entry('pump', now, { amountMl: 75 }),
  ]
  assert.deepEqual(dailyTotals(entries, now, now, now).total, {
    feeds: 2, bottles: 1, bottleMl: 45, solids: 1, nursing: 0, nursingMs: 0, diapers: 2,
    wet: 2, dirty: 1, dry: 0, pumps: 1, pumpedMl: 75, sleepMs: 0, tummyMs: 0,
  })
})

test('clearing or reversing a report date never counts entries outside the range', () => {
  const records = [entry('diaper', at(1, 12), { diaper: 'wet' })]
  for (const start of [Number.NaN, at(2, 0)]) {
    assert.deepEqual(dailyTotals(records, start, at(1, 18), at(3, 0)).days, [])
  }
})

test('calendar days include actual elapsed time over daylight saving changes', () => {
  const tz = process.env.TZ
  try {
    process.env.TZ = 'America/Denver'
    for (const [month, day, hours] of [[2, 8, 23], [10, 1, 25]]) {
      const start = new Date(2026, month, day).getTime()
      const end = localDay(start, 1)
      const { days } = dailyTotals([sleep(start, end)], start, start, end)
      assert.equal(days.length, 1)
      assert.equal(days[0].sleepMs, hours * hour)
    }
  } finally {
    if (tz == null) delete process.env.TZ
    else process.env.TZ = tz
  }
})

const naps = [6, 8, 10, 12].map(h => sleep(at(1, h), at(1, h, 45)))

test('estimates require enough history, suppress stale predictions, and pause during a sleep', () => {
  assert.equal(sleepEstimate([], at(1, 13)).time, undefined)
  assert.equal(sleepEstimate(naps.slice(0, 3), at(1, 11)).time, undefined)
  assert.equal(sleepEstimate(naps, at(1, 14, 30)).time, undefined)
  assert.equal(sleepEstimate(naps, at(16, 13)).time, undefined)
  const active = sleepEstimate([...naps, entry('sleep', at(1, 13), { running: true })], at(1, 13))
  assert.equal(active.label, 'Sleeping now')
  assert.equal(active.time, undefined)
})

test('nap predictions tolerate unsorted logs, overlaps, brief interruptions, and missing nights', () => {
  const logs = [
    sleep(at(1, 12, 22), at(1, 12, 45)), sleep(at(1, 12), at(1, 12, 20)),
    sleep(at(1, 6, 12), at(1, 6, 35)), ...naps.slice(0, 3),
    sleep(at(0, 6), at(0, 7)),
  ]
  const estimate = sleepEstimate(logs, at(1, 13))
  assert.equal(estimate.label, 'Next nap')
  assert.equal(estimate.time, at(1, 13, 50))
  assert.equal(estimate.end, at(1, 14, 10))
})

test('a consistent longer evening sleep can predict bedtime across midnight', () => {
  const nights = [1, 2, 3].map(day => sleep(at(day, 23, 55), at(day + 1, 3, 15)))
  const estimate = sleepEstimate([...nights, sleep(at(4, 22), at(4, 22, 50))], at(4, 23))
  assert.equal(estimate.label, 'Bedtime')
  assert.equal(estimate.time, at(4, 23, 40))
  assert.equal(estimate.end, at(5, 0, 10))
})

test('computeAxis produces nice ascending ticks and maps values to percentages', () => {
  const zeroAxis = computeAxis([1, 3, 7], { zero: true, integer: true })
  assert.equal(zeroAxis.ticks[0], 0)
  assert.ok(zeroAxis.ticks.at(-1)! >= 7)
  assert.equal(zeroAxis.percent(0), 0)
  assert.equal(zeroAxis.percent(zeroAxis.ticks.at(-1)!), 100)

  const growthAxis = computeAxis([4.1, 4.4, 4.9])
  assert.ok(growthAxis.ticks[0] <= 4.1)
  assert.ok(growthAxis.ticks.at(-1)! >= 4.9)
  assert.ok(growthAxis.percent(4.4) > 0 && growthAxis.percent(4.4) < 100)
})

test('buildReport validates ranges, partitions growth/medical/notes, and tracks active timers', () => {
  const now = at(10, 15)
  const baby = { birthDate: '2026-02-01' }
  const entries: Entry[] = [
    entry('growth', at(8, 10), { weightG: 4200 }),
    entry('vaccine', at(9, 11), { title: 'HepB' }),
    entry('milestone', at(9, 12), { title: 'First smile' }),
    entry('feed', at(10, 9), { method: 'bottle', amountMl: 90, note: 'Hungry' }),
    entry('sleep', at(10, 14), { running: true }),
    entry('visit', at(15, 10), { title: 'Future checkup' }),
  ]

  const report = buildReport(entries, baby, '2026-02-08', '2026-02-10', now)
  assert.equal(report.valid, true)
  assert.equal(report.growth.length, 1)
  assert.equal(report.medical.length, 1)
  assert.equal(report.medical[0].kind, 'vaccine')
  assert.equal(report.notes.length, 2)
  assert.equal(report.active, true)
  assert.equal(report.total.bottleMl, 90)
  assert.equal(report.total.sleepMs, hour)

  const reversed = buildReport(entries, baby, '2026-02-10', '2026-02-08', now)
  assert.equal(reversed.valid, false)
  assert.deepEqual(reversed.days, [])
  assert.deepEqual(reversed.growth, [])

  const historical = buildReport(entries, baby, '2026-02-08', '2026-02-09', now)
  assert.equal(historical.valid, true)
  assert.equal(historical.active, false)
})
